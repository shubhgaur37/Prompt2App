package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.project.file.FileNodeResponse;
import com.Shubh.Projects.Prompt2App.dto.project.file.FileContentResponse;
import com.Shubh.Projects.Prompt2App.entity.ChatEvent;
import com.Shubh.Projects.Prompt2App.entity.ChatMessage;
import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.entity.ChatSessionId;
import com.Shubh.Projects.Prompt2App.entity.UsageLog;
import com.Shubh.Projects.Prompt2App.enums.ChatEventType;
import com.Shubh.Projects.Prompt2App.llm.LLMResponseParser;
import com.Shubh.Projects.Prompt2App.llm.advisors.BuildErrorContextAdvisor;
import com.Shubh.Projects.Prompt2App.llm.advisors.FileTreeAdvisor;
import com.Shubh.Projects.Prompt2App.repository.ChatMessageRepository;
import com.Shubh.Projects.Prompt2App.repository.ChatSessionRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.BuildErrorResolverService;
import com.Shubh.Projects.Prompt2App.service.ChatService;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import com.Shubh.Projects.Prompt2App.service.TelemetryService;
import com.Shubh.Projects.Prompt2App.service.GenerationMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AIGenerationRepairTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void savesBeforeBuildingAndAppendsRepairToTheOriginalTurn(boolean repairSucceeds) {
        ChatSessionRepository sessions = mock(ChatSessionRepository.class);
        ChatMessageRepository messages = mock(ChatMessageRepository.class);
        ProjectFileService files = mock(ProjectFileService.class);
        BuildErrorResolverService resolver = mock(BuildErrorResolverService.class);
        ChatService chatService = mock(ChatService.class);
        AuthUtil auth = mock(AuthUtil.class);
        Tracer tracer = mock(Tracer.class);
        List<UsageLog> usage = new CopyOnWriteArrayList<>();
        TelemetryService telemetry = new TelemetryService(null) {
            @Override public Mono<Void> record(UsageLog row) { return Mono.fromRunnable(() -> usage.add(row)); }
        };
        when(auth.getCurrentUserId()).thenReturn(7L);
        when(sessions.findById(any())).thenReturn(Optional.of(ChatSession.builder()
                .chatSessionId(new ChatSessionId(3L, 7L)).build()));
        when(files.getFileTree(3L)).thenReturn(List.of(new FileNodeResponse("src/App.tsx")));
        when(files.getFileContent(3L, "src/App.tsx")).thenReturn(new FileContentResponse("src/App.tsx", "broken"));
        when(messages.saveAll(anyList())).thenAnswer(invocation -> {
            List<ChatMessage> pair = invocation.getArgument(0);
            pair.get(0).setId(10L);
            pair.get(1).setId(11L);
            return pair;
        });
        when(resolver.build(3L, 7L)).thenReturn(
                Mono.just(new BuildErrorResolverService.BuildResult(null, "src/App.tsx(2,1): Invalid import in App.tsx", true)),
                Mono.just(repairSucceeds
                        ? new BuildErrorResolverService.BuildResult("http://project-3.localhost:8090", null, false)
                        : new BuildErrorResolverService.BuildResult(null, "Still failing", true)));

        List<Prompt> prompts = new ArrayList<>();
        ChatModel model = new ChatModel() {
            public ChatResponse call(Prompt prompt) { throw new UnsupportedOperationException(); }
            public ChatOptions getOptions() { return ToolCallingChatOptions.builder().build(); }
            public Flux<ChatResponse> stream(Prompt prompt) {
                prompts.add(prompt);
                AssistantMessage response;
                if (prompts.size() == 2) {
                    response = AssistantMessage.builder().content("").toolCalls(List.of(
                            new AssistantMessage.ToolCall("read-file", "function", "Read_Files", "{\"paths\":[\"src/App.tsx\"]}")))
                            .build();
                } else {
                    String code = prompts.size() == 1 ? "broken" : "fixed";
                    response = new AssistantMessage("<file path=\"src/App.tsx\">\n" + code + "\n</file>");
                }
                return Flux.just(ChatResponse.builder().generations(List.of(new Generation(response)))
                        .metadata(ChatResponseMetadata.builder().usage(new DefaultUsage(20, 5, 25)).build()).build());
            }
        };
        var registry = new SimpleMeterRegistry();
        var metrics = spy(new GenerationMetrics(registry));
        var service = new AIGenerationServiceImpl(sessions, files, resolver, chatService, ChatClient.create(model),
                auth, new FileTreeAdvisor(files), new BuildErrorContextAdvisor(), telemetry, tracer,
                new LLMResponseParser(), messages, metrics);

        List<String> stream = service.streamResponse("Build a todo app", 3L).collectList().block(Duration.ofSeconds(5));
        assertNotNull(stream);
        assertTrue(stream.contains("<status>BUILDING</status>"));
        assertTrue(stream.contains("<status>REPAIRING</status>"));
        assertTrue(stream.contains("<error filename=\"src/App.tsx\">src/App.tsx(2,1): Invalid import in App.tsx</error>"));
        assertEquals(repairSucceeds ? "<preview>http://project-3.localhost:8090</preview>"
                : "<build-failed>Still failing</build-failed>", stream.getLast());
        assertEquals(3, prompts.size());
        assertFalse(prompts.getFirst().toString().contains("Invalid import in App.tsx"));
        assertTrue(prompts.getLast().toString().contains("Invalid import in App.tsx"));
        assertTrue(prompts.getLast().toString().contains("<error filename=\"src/App.tsx\">"));
        // The original repair context stays in place before the tool history on the next model call.
        assertEquals(prompts.get(1).getInstructions(), prompts.getLast().getInstructions().subList(0,
                prompts.get(1).getInstructions().size()));
        assertEquals(MessageType.TOOL, prompts.getLast().getInstructions().getLast().getMessageType());
        assertEquals(3, usage.size());
        assertEquals(usage.getFirst().getGenerationId(), usage.getLast().getGenerationId());
        assertEquals(List.of(1, 2, 3), usage.stream().map(UsageLog::getInvocationOrder).toList());
        verify(files, times(2)).getFileTree(3L); // Initial generation and repair, not each tool round.
        verify(files).getFileContent(3L, "src/App.tsx");

        var order = inOrder(files, messages, resolver, chatService);
        order.verify(files).saveProjectFile(3L, 7L, "src/App.tsx", "broken");
        order.verify(messages).saveAll(anyList());
        order.verify(resolver).build(3L, 7L);
        order.verify(chatService).appendEvents(eq(10L), eq(11L), argThat(events ->
                events.stream().map(ChatEvent::getType).toList().equals(List.of(ChatEventType.BUILD_ERROR, ChatEventType.REPAIR))
                        && "src/App.tsx".equals(events.getFirst().getFilePath()) && events.getFirst().getTokensUsed() == 0),
                eq(0), eq(0));
        order.verify(files).saveProjectFile(3L, 7L, "src/App.tsx", "fixed");
        order.verify(chatService).appendEvents(eq(10L), eq(11L), argThat(events ->
                events.size() == 1 && events.getFirst().getSequenceOrder() == 4), eq(40), eq(10));
        order.verify(resolver).build(3L, 7L);
        if (!repairSucceeds) {
            order.verify(chatService).appendEvents(eq(10L), eq(11L), argThat(events -> events.size() == 1
                    && events.getFirst().getType() == ChatEventType.BUILD_ERROR), eq(0), eq(0));
        }
        verify(resolver, times(2)).build(3L, 7L);
        verify(messages, times(1)).saveAll(anyList());
        assertEquals(1, registry.get("prompt2app.generation.started").counter().count());
        assertEquals(1, registry.get("prompt2app.generation.repairs").counter().count());
        assertEquals(1, registry.get("prompt2app.generation.first_text").timer().count());
        assertEquals(3, registry.get("prompt2app.llm.calls").tag("status", "completed").counter().count());
        assertEquals(1, registry.get("prompt2app.generation.build_attempts")
                .tags("attempt", "initial", "outcome", "repairable_failure").counter().count());
        assertEquals(1, registry.get("prompt2app.generation.build_attempts")
                .tags("attempt", "repair", "outcome", repairSucceeds ? "succeeded" : "repairable_failure").counter().count());
        // The terminal observation runs in doFinally, which can follow the downstream completion signal.
        verify(metrics, timeout(1000)).generationFinished(any(), eq(repairSucceeds
                ? GenerationMetrics.Outcome.REPAIRED : GenerationMetrics.Outcome.BUILD_FAILED), eq(3));
    }
}
