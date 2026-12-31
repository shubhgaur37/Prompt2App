package com.Shubh.Projects.Prompt2App.llm;

import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.entity.ChatMessage;
import com.Shubh.Projects.Prompt2App.mapper.ChatMapper;
import org.mapstruct.factory.Mappers;
import com.Shubh.Projects.Prompt2App.entity.UsageLog;
import com.Shubh.Projects.Prompt2App.llm.advisors.TelemetryAdvisor;
import com.Shubh.Projects.Prompt2App.service.TelemetryService;
import com.Shubh.Projects.Prompt2App.service.GenerationMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.annotation.Tool;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class TelemetryAdvisorTest {
    private final List<UsageLog> rows = new CopyOnWriteArrayList<>();
    private final TelemetryService telemetryService = new TelemetryService(null) {
        @Override public Mono<Void> record(UsageLog row) {
            return Mono.fromRunnable(() -> rows.add(row));
        }
    };

    private final ChatSession chatSession = new ChatSession();
    private final UUID generationId = UUID.randomUUID();
    private final AtomicInteger invocationOrder = new AtomicInteger();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final GenerationMetrics metrics = new GenerationMetrics(registry);
    private final TelemetryAdvisor telemetryAdvisor = new TelemetryAdvisor(telemetryService, chatSession, "trace-1",
            generationId, invocationOrder, metrics);

    private ChatClient.ChatClientRequestSpec request(Supplier<Flux<ChatResponse>> responses) {
        return request(telemetryAdvisor, responses);
    }

    private ChatClient.ChatClientRequestSpec request(TelemetryAdvisor telemetryAdvisor, Supplier<Flux<ChatResponse>> responses) {
        ChatModel model = new ChatModel() {
            public ChatResponse call(Prompt prompt) { throw new UnsupportedOperationException(); }
            public ChatOptions getOptions() { return ToolCallingChatOptions.builder().build(); }
            public Flux<ChatResponse> stream(Prompt prompt) { return responses.get(); }
        };
        return ChatClient.create(model).prompt().user("Read the file")
                .advisors(telemetryAdvisor);
    }

    public static class Tools {
        @Tool(description = "Read a file") public String read() { return "source"; }
    }

    private ChatResponse usage(int input, Long cached) {
        return ChatResponse.builder().generations(List.of())
                .metadata(ChatResponseMetadata.builder().model("test-model")
                        .usage(new DefaultUsage(input, 5, input + 5, null, cached, null)).build()).build();
    }

    @Test
    void eachRoundHasItsOwnUsageEvenWithRepeatedMetadata() {
        AtomicInteger calls = new AtomicInteger();
        var tool = AssistantMessage.builder().content("").toolCalls(List.of(
                new AssistantMessage.ToolCall("id", "function", "read", "{}"))).build();
        var first = new ChatResponse(List.of(new Generation(tool)), usage(100, 0L).getMetadata());
        var second = new ChatResponse(List.of(new Generation(new AssistantMessage("Done"))));
        request(() -> calls.incrementAndGet() == 1 ? Flux.just(first)
                : Flux.just(second, usage(200, 90L), usage(200, 90L)))
                .tools(new Tools()).stream().chatResponse().blockLast(Duration.ofSeconds(5));
        assertEquals(2, calls.get(), "model calls");
        assertEquals(2, rows.size(), "telemetry rows");
        assertEquals(rows.getFirst().getGenerationId(), rows.getLast().getGenerationId());
        assertEquals(List.of(1, 2), rows.stream().map(UsageLog::getInvocationOrder).toList());
        assertEquals(List.of(105, 205), rows.stream().map(UsageLog::getTotalTokens).toList());
        assertEquals(90L, rows.getLast().getCachedTokens());
        assertEquals("trace-1", rows.getLast().getTraceId());
        assertEquals(new TelemetryAdvisor.MessageTokens(300, 10), telemetryAdvisor.messageTokens());
        assertEquals(2, registry.get("prompt2app.llm.calls").tag("status", "completed").counter().count());
        assertEquals(300, registry.get("prompt2app.llm.tokens").tag("kind", "input").counter().count());
        assertEquals(90, registry.get("prompt2app.llm.tokens").tag("kind", "cached_input").counter().count());
    }

    @Test
    void repairKeepsGenerationAndInvocationOrderAcrossTraces() {
        request(() -> Flux.just(usage(100, 0L)))
                .stream().chatResponse().blockLast(Duration.ofSeconds(5));

        TelemetryAdvisor repairTelemetryAdvisor = new TelemetryAdvisor(telemetryService, chatSession, "trace-2",
                generationId, invocationOrder, metrics);
        assertEquals(new TelemetryAdvisor.MessageTokens(null, null), repairTelemetryAdvisor.messageTokens());
        request(repairTelemetryAdvisor, () -> Flux.just(usage(200, 90L)))
                .stream().chatResponse().blockLast(Duration.ofSeconds(5));

        assertEquals(List.of(generationId, generationId), rows.stream().map(UsageLog::getGenerationId).toList());
        assertEquals(List.of(1, 2), rows.stream().map(UsageLog::getInvocationOrder).toList());
        assertEquals(List.of("trace-1", "trace-2"), rows.stream().map(UsageLog::getTraceId).toList());
        assertEquals(new TelemetryAdvisor.MessageTokens(100, 5), telemetryAdvisor.messageTokens());
        assertEquals(new TelemetryAdvisor.MessageTokens(200, 5), repairTelemetryAdvisor.messageTokens());
    }

    @Test
    void missingUsageIsNotRecordedAsZeroOnMessages() {
        var text = new ChatResponse(List.of(new Generation(new AssistantMessage("Done"))));
        request(() -> Flux.just(text)).stream().chatResponse().blockLast(Duration.ofSeconds(5));
        assertEquals(new TelemetryAdvisor.MessageTokens(null, null), telemetryAdvisor.messageTokens());
    }

    @Test
    void chatHistoryExposesMessageTotalsAndEventBodyEstimates() {
        var events = new LLMResponseParser().parseChatEvents("""
                <message phase="start">Hello</message>
                <tool args="src/App.tsx">Hello</tool>
                <file path="src/App.tsx">Hello</file>
                """);
        var message = ChatMessage.builder().chatEvents(events).tokensUsed(42).build();
        var history = Mappers.getMapper(ChatMapper.class).toListOfChatResponse(List.of(message));
        assertEquals(42, history.getFirst().tokensUsed());
        assertEquals(3, history.getFirst().chatEvents().size());
        history.getFirst().chatEvents().forEach(event -> assertEquals(1, event.tokensUsed()));
    }

    @Test
    void cancellationKeepsTheLastReportedUsage() {
        var response = new ChatResponse(List.of(new Generation(new AssistantMessage("part"))),
                usage(20, null).getMetadata());
        request(() -> Flux.just(response).concatWith(Flux.never()))
                .stream().chatResponse().take(1).blockLast(Duration.ofSeconds(5));
        assertEquals(1, rows.size());
        assertEquals(UsageLog.Status.CANCELLED, rows.getFirst().getStatus());
        assertEquals(25, rows.getFirst().getTotalTokens());
        assertNull(rows.getFirst().getCachedTokens());
    }

    @Test
    void providerFailureIsPropagatedAndMissingUsageRemainsUnknown() {
        assertThrows(IllegalStateException.class, () -> request(() -> Flux.error(new IllegalStateException("failure")))
                .stream().chatResponse().blockLast(Duration.ofSeconds(5)));
        assertEquals(1, rows.size());
        assertEquals(UsageLog.Status.FAILED, rows.getFirst().getStatus());
        assertNull(rows.getFirst().getTotalTokens());
        assertNull(rows.getFirst().getCachedTokens());
    }
}
