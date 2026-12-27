package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.entity.ChatEvent;
import com.Shubh.Projects.Prompt2App.entity.ChatMessage;
import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.entity.ChatSessionId;
import com.Shubh.Projects.Prompt2App.enums.ChatEventType;
import com.Shubh.Projects.Prompt2App.enums.MessageRole;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.llm.AIPromptConfig;
import com.Shubh.Projects.Prompt2App.llm.LLMResponseParser;
import com.Shubh.Projects.Prompt2App.llm.advisors.FileTreeAdvisor;
import com.Shubh.Projects.Prompt2App.llm.advisors.TelemetryAdvisor;
import com.Shubh.Projects.Prompt2App.service.TelemetryService;
import io.micrometer.tracing.Tracer;
import com.Shubh.Projects.Prompt2App.llm.tools.CodeGenerationTools;
import com.Shubh.Projects.Prompt2App.repository.ChatMessageRepository;
import com.Shubh.Projects.Prompt2App.repository.ChatSessionRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.AIGenerationService;
import com.Shubh.Projects.Prompt2App.service.DeploymentService;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Service
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Slf4j
public class AIGenerationServiceImpl implements AIGenerationService {
    ChatSessionRepository chatSessionRepository;
    ProjectFileService projectFileService;
    DeploymentService deploymentService;
    ChatClient chatClient;
    AuthUtil authUtil;
    FileTreeAdvisor fileTreeAdvisor;
    TelemetryService telemetryService;
    Tracer tracer;
    LLMResponseParser llmResponseParser;

    ChatMessageRepository chatMessageRepository;

    @Override
    @PreAuthorize("@security.canEditProject(#projectId)")
    public Flux<String> streamResponse(String userPrompt, Long projectId) {
        Long userId = authUtil.getCurrentUserId();

        // Create a chat session if not exists
        ChatSession chatSession = createChatSessionIfNotExists(projectId, userId);

        // Each call has its own builder. With one subscription, Reactor serializes appends
        // and the background worker reads the result only after completion.
        StringBuilder llmResponseBuffer = new StringBuilder();

        Map<String, Object> advisorParams = Map.of(
                "userId", userId,
                "projectId", projectId
        );
        CodeGenerationTools codeGenerationTools = new CodeGenerationTools(projectFileService, projectId);

        // The generation owns its ID and invocation counter. A later repair can create
        // another advisor with the same ID and counter, even under a different trace.
        UUID generationId = UUID.randomUUID();
        AtomicInteger invocationOrder = new AtomicInteger();
        // Capture the trace before switching threads. One upstream trace can span several generations.
        var span = tracer.currentSpan();
        TelemetryAdvisor telemetryAdvisor = new TelemetryAdvisor(telemetryService, chatSession,
                span == null ? null : span.context().traceId(), generationId, invocationOrder);

        // "Thought for" estimates backend time to first text (TTFT). It cannot isolate model reasoning.
        // Start after authorization and session setup. Include the wait for subscription, file tree
        // lookup, network latency, model processing and any tool calls before the first text chunk.
        // The old timer ran until doOnComplete, including later tool calls and the rest of generation.
        // Neither timer includes the background file and chat saves.
        long startNanos = System.nanoTime();
        // Java requires captured local variables inside lambda to be final or effectively final.
        // Each invocation gets its own AtomicLong. The lambda changes its value
        // without reassigning the firstTextNanos reference.
        AtomicLong firstTextNanos = new AtomicLong(-1L);
        log.info("AI generation started | projectId={} generationId={} promptChars={}",
                projectId, generationId, userPrompt.length());

        return chatClient.prompt()
                // Spring AI sends the first system message as top-level instructions,
                // which GPT-6.2+ bills uncached. The next becomes a cacheable message.
                .system("Follow the developer instructions.")
                .messages(new SystemMessage(AIPromptConfig.SYSTEM_PROMPT))
                .user(userPrompt)
                .tools(codeGenerationTools)
                .advisors(advisorSpec -> advisorSpec
                        .params(advisorParams)
                        .advisors(fileTreeAdvisor, telemetryAdvisor))
                .stream()
                .chatResponse()
                // A chunk can carry usage or finish metadata without generated text.
                // If the lambda returns null, mapNotNull skips this chunk and the Flux continues.
                // Neither the buffer nor the SSE client receives a value for that chunk.
                // <String> makes the output type explicit for the IDE. Java can infer it from getText().
                // The following doOn... callbacks preserve Flux<String>, including doOnError.
                .<String>mapNotNull(response -> {
                    var result = response.getResult();
                    if (result == null || result.getOutput() == null) {
                        return null;
                    }
                    return result.getOutput().getText();
                })
                // Preserve whitespace-only chunks. Example: "return", " ", null, "value;"
                // must produce "return value;" even when metadata arrives between tokens.
                .doOnNext(content -> {
                    // -1 means no text yet. Even part of the opening <message> tag stops the timer.
                    if (!content.isEmpty() && firstTextNanos.get() == -1L) {
                        firstTextNanos.compareAndSet(-1L, System.nanoTime() - startNanos);
                        log.info("First AI text received | ttftMs={}",
                                Duration.ofNanos(firstTextNanos.get()).toMillis());
                    }
                    llmResponseBuffer.append(content);
                })
                .doOnComplete(() -> log.info("AI stream completed | projectId={} elapsedMs={} responseChars={}",
                        projectId, elapsedMillis(startNanos), llmResponseBuffer.length()))
                // concatWith subscribes to the save only after the AI stream completes successfully.
                // Previously schedule() returned immediately, allowing SSE to finish before the files were saved.
                // The frontend relies on successful SSE completion before enabling Preview.
                // Waiting for file and chat persistence prevents deployment from reading partially saved files.
                // The SSE stream now completes only after finalizeChat finishes successfully.
                // fromRunnable emits no text, preserving the frontend parser's existing format.
                .concatWith(Mono.<String>fromRunnable(() -> {
                    Duration timeToFirstText = Duration.ofNanos(Math.max(0L, firstTextNanos.get()));
                    finalizeChat(chatSession, llmResponseBuffer.toString(), userPrompt,
                            timeToFirstText, telemetryAdvisor.messageTokens());
                    log.info("AI generation saved | projectId={} totalMs={}",
                            projectId, elapsedMillis(startNanos));
                }).subscribeOn(Schedulers.boundedElastic()))
                // Cancellation can come from a disconnected SSE client during generation or persistence.
                .doOnCancel(() -> log.info("AI stream cancelled | projectId={} elapsedMs={}",
                        projectId, elapsedMillis(startNanos)))
                // Passing the Throwable last logs the full stack trace and nested causes,
                // including provider failures and exceptions during the concatenated save.
                .doOnError(error -> log.error("AI streaming failed for project {}", projectId, error));
    }

    private long elapsedMillis(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
    }

    private void finalizeChat(ChatSession chatSession, String completeLLMResponse, String userPrompt,
                              Duration timeToFirstText, TelemetryAdvisor.MessageTokens tokens) {

        ChatSessionId chatSessionId = chatSession.getChatSessionId();
        List<ChatEvent> chatEventList = llmResponseParser.parseChatEvents(completeLLMResponse);
        // Compare the last generated root package.json with the stored content BEFORE
        // overwriting it. An unchanged manifest may still appear in the model's output.
        boolean packageJsonChanged = hasPackageJsonChanged(chatSessionId.getProjectId(), chatEventList);
        if (chatEventList.isEmpty()) {
            log.warn("No recognized AI response tags | responseChars={}",
                    completeLLMResponse.length());
        }
        log.debug("AI response parsed | parsedEvents={}", chatEventList.size());

        // create a user message, events only saved for assistant message
        ChatMessage userMessage = ChatMessage.builder()
                .role(MessageRole.USER)
                .tokensUsed(tokens.input())
                .chatSession(chatSession)
                .content(userPrompt)
                .build();

        // create assistant message
        ChatMessage assistantMessage = ChatMessage.builder()
                .role(MessageRole.ASSISTANT)
                .tokensUsed(tokens.output())
                .chatEvents(chatEventList)
                .chatSession(chatSession)
                .content("--ASSISTANT MESSAGE--")
                .build();

        // THOUGHT is a UI estimate of the initial wait. A metadata-only stream has no first text.
        // Parsed events start at 1, so @OrderBy loads this event first even though we append it at the end of list
        if (!completeLLMResponse.isEmpty()) {
            chatEventList.add(ChatEvent.builder()
                    .type(ChatEventType.THOUGHT)
                    .tokensUsed(0) // This timing label is generated locally.
                    .content("Thought for " + timeToFirstText.toSeconds() + "s")
                    .sequenceOrder(0)
                    .build());
        }

        int filesSaved = 0;
        for (ChatEvent chatEvent : chatEventList) {
            if (chatEvent.getType() == ChatEventType.FILE_EDIT) {
                projectFileService.saveProjectFile(chatSessionId.getProjectId(), chatSessionId.getUserId(),
                        chatEvent.getFilePath(), chatEvent.getContent());
                filesSaved++;
            }
            // Cascading persists the events, but each event owns its message foreign key.
            chatEvent.setChatMessage(assistantMessage);
        }

        // Save both messages in one transaction. Saving the cascaded events again
        // previously caused Hibernate to SELECT each detached event for a merge.
        chatMessageRepository.saveAll(List.of(userMessage, assistantMessage));
        log.debug("AI chat persisted | messages=2 events={} filesSaved={}",
                chatEventList.size(), filesSaved);

        if (packageJsonChanged) {
            // All generated files have reached MinIO. The deployment service checks for a
            // live assigned preview and installs only if its installed package hash differs.
            // Run separately so a slow or failed install doesn't delay chat SSE completion
            // or make an already saved generation appear to have failed.
            refreshPreviewDependencies(chatSessionId.getProjectId());
        }
    }

    private boolean hasPackageJsonChanged(Long projectId, List<ChatEvent> chatEvents) {
        String updatedPackageJson = chatEvents.stream()
                .filter(event -> event.getType() == ChatEventType.FILE_EDIT)
                .filter(event -> "package.json".equals(event.getFilePath()) || "/package.json".equals(event.getFilePath()))
                .map(ChatEvent::getContent)
                .reduce((previous, current) -> current)
                .orElse(null);

        if (updatedPackageJson == null) {
            return false;
        }
        try {
            String existingPackageJson = projectFileService.getFileContent(projectId, "package.json").content();
            return !Objects.equals(existingPackageJson, updatedPackageJson);
        } catch (ResourceNotFoundException e) {
            // A new manifest is a change, even if the project had no package.json before.
            return true;
        } catch (RuntimeException e) {
            // A failed comparison should not prevent saving the generated files. The runner
            // will still compare its installed hash before deciding whether to install.
            log.warn("Could not compare package.json for project {}", projectId, e);
            return true;
        }
    }

    private void refreshPreviewDependencies(Long projectId) {
        // This is an internal operation for an already authorized generation. No JWT
        // lookup is needed on the asynchronous worker. Retry only when another deployment
        // owns the same project lock, and never automatically retry a failing build/install.
        Mono.fromRunnable(() -> deploymentService.refreshDependenciesIfActive(projectId))
                .subscribeOn(Schedulers.boundedElastic())
                .retryWhen(Retry.fixedDelay(60, Duration.ofSeconds(10))
                        .filter(error -> error instanceof ResponseStatusException ex
                                && ex.getStatusCode() == HttpStatus.CONFLICT))
                .doOnError(error -> log.error("Preview dependency refresh failed for project {}", projectId, error))
                .onErrorComplete()
                .subscribe();
    }

    private ChatSession createChatSessionIfNotExists(Long projectId, Long userId) {
        ChatSessionId chatSessionId = new ChatSessionId(projectId,userId);
        return chatSessionRepository
                .findById(chatSessionId)
                .orElseGet(() -> chatSessionRepository
                        .save(ChatSession.builder().chatSessionId(chatSessionId).build()));
    }
}
