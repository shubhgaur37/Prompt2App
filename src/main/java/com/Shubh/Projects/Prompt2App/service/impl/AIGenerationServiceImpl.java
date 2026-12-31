package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.entity.ChatEvent;
import com.Shubh.Projects.Prompt2App.entity.ChatMessage;
import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.entity.ChatSessionId;
import com.Shubh.Projects.Prompt2App.enums.ChatEventType;
import com.Shubh.Projects.Prompt2App.enums.MessageRole;
import com.Shubh.Projects.Prompt2App.llm.AIPromptConfig;
import com.Shubh.Projects.Prompt2App.llm.LLMResponseParser;
import com.Shubh.Projects.Prompt2App.llm.advisors.FileTreeAdvisor;
import com.Shubh.Projects.Prompt2App.llm.advisors.BuildErrorContextAdvisor;
import com.Shubh.Projects.Prompt2App.llm.advisors.TelemetryAdvisor;
import com.Shubh.Projects.Prompt2App.service.TelemetryService;
import com.Shubh.Projects.Prompt2App.service.GenerationMetrics;
import com.Shubh.Projects.Prompt2App.service.GenerationMetrics.Outcome;
import io.micrometer.tracing.Tracer;
import com.Shubh.Projects.Prompt2App.llm.tools.CodeGenerationTools;
import com.Shubh.Projects.Prompt2App.repository.ChatMessageRepository;
import com.Shubh.Projects.Prompt2App.repository.ChatSessionRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.AIGenerationService;
import com.Shubh.Projects.Prompt2App.service.BuildErrorResolverService;
import com.Shubh.Projects.Prompt2App.service.ChatService;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Service
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Slf4j
public class AIGenerationServiceImpl implements AIGenerationService {
    ChatSessionRepository chatSessionRepository;
    ProjectFileService projectFileService;
    BuildErrorResolverService buildErrorResolverService;
    ChatService chatService;
    ChatClient chatClient;
    AuthUtil authUtil;
    FileTreeAdvisor fileTreeAdvisor;
    BuildErrorContextAdvisor buildErrorContextAdvisor;
    TelemetryService telemetryService;
    Tracer tracer;
    LLMResponseParser llmResponseParser;

    ChatMessageRepository chatMessageRepository;
    GenerationMetrics metrics;

    static final int MAX_REPAIR_ATTEMPTS = 1;

    // One context per user request. Repair attempts reuse these IDs and event positions.
    @RequiredArgsConstructor
    private static class GenerationContext {
        final ChatSession chatSession;
        final String userPrompt;
        final String traceId;
        final UUID generationId;
        final AtomicInteger invocationOrder;
        Long userMessageId;
        Long assistantMessageId;
        int nextSequence = 1;
        volatile Outcome outcome = Outcome.FAILED;
    }

    @Override
    @PreAuthorize("@security.canEditProject(#projectId)")
    public Flux<String> streamResponse(String userPrompt, Long projectId) {
        Long userId = authUtil.getCurrentUserId();
        ChatSession chatSession = createChatSessionIfNotExists(projectId, userId);

        // The generation owns its ID and invocation counter. A later repair can create
        // another advisor with the same ID and counter, even under a different trace.
        UUID generationId = UUID.randomUUID();
        AtomicInteger invocationOrder = new AtomicInteger();

        // Capture the trace ID on the request thread. The authenticated user ID is already
        // part of the chat session and can be passed explicitly to the build worker.
        var span = tracer.currentSpan();
        GenerationContext context = new GenerationContext(chatSession, userPrompt,
                span == null ? null : span.context().traceId(), generationId, invocationOrder);

        // Start one timer per subscribed user request. Tool rounds and automatic repairs
        // run inside it, so the final outcome reflects whether a preview could be deployed.
        return Flux.defer(() -> {
                    var sample = metrics.generationStarted();
                    return Flux.defer(() -> generateAttempt(context, null, 0))
                            .doFinally(signal -> {
                                Outcome outcome = signal == SignalType.CANCEL ? Outcome.CANCELLED :
                                        signal == SignalType.ON_ERROR ? Outcome.FAILED : context.outcome;
                                metrics.generationFinished(sample, outcome, context.invocationOrder.get());
                            });
                })
                .doOnCancel(() -> log.info("Generation cancelled | projectId={} generationId={}",
                        projectId, context.generationId))
                .doOnError(error -> log.error("AI generation failed for project {}", projectId, error));
    }

    // repairAttempt starts at 0 for the original generation and increases for each automatic repair.
    private Flux<String> generateAttempt(GenerationContext context, String deploymentError, int repairAttempt) {
        ChatSessionId chatSessionId = context.chatSession.getChatSessionId();
        Long projectId = chatSessionId.getProjectId();
        StringBuilder llmResponseBuffer = new StringBuilder();
        Map<String, Object> advisorParams = new HashMap<>(Map.of(
                "userId", chatSessionId.getUserId(), "projectId", projectId));
        if (deploymentError != null) {
            // Context belongs to this repair request. Spring AI keeps that context during tool rounds.
            advisorParams.put(BuildErrorContextAdvisor.BUILD_ERROR, deploymentError);
        }
        CodeGenerationTools codeGenerationTools = new CodeGenerationTools(projectFileService, projectId, metrics);
        // Each attempt measures its own usage. The generation ID and counter stay shared across repairs.
        TelemetryAdvisor telemetryAdvisor = new TelemetryAdvisor(telemetryService, context.chatSession,
                context.traceId, context.generationId, context.invocationOrder, metrics);

        long startNanos = System.nanoTime();
        // -1 means no text has arrived. Each attempt has its own timer and response buffer.
        AtomicLong firstTextMillis = new AtomicLong(-1L);
        log.info("AI generation started | projectId={} generationId={} repairAttempt={}",
                projectId, context.generationId, repairAttempt);

        return chatClient.prompt()
                // Keep the reusable system prompt in a separate message for prompt caching.
                .system("Follow the developer instructions.")
                .messages(new SystemMessage(AIPromptConfig.SYSTEM_PROMPT))
                .user(context.userPrompt)
                .tools(codeGenerationTools)
                .advisors(advisorSpec -> advisorSpec.params(advisorParams)
                        .advisors(fileTreeAdvisor, buildErrorContextAdvisor, telemetryAdvisor))
                .stream()
                .chatResponse()
                .<String>mapNotNull(response -> {
                    var result = response.getResult();
                    if (result == null || result.getOutput() == null) return null;
                    return result.getOutput().getText();
                })
                // Metadata-only chunks are skipped; whitespace-only text is kept as part of code.
                .doOnNext(content -> {
                    if (!content.isEmpty() && firstTextMillis.compareAndSet(-1L, elapsedMillis(startNanos))) {
                        log.info("First AI text received | ttftMs={}", firstTextMillis.get());
                        if (repairAttempt == 0) metrics.firstText(firstTextMillis.get());
                    }
                    llmResponseBuffer.append(content);
                })
                // Keep SSE open after the LLM stream ends: first commit the files and chat,
                // then verify the project. A repair starts a fresh model request through the advisors.
                // concatWith waits for the LLM to complete. defer also delays reading the buffer
                // and usage totals until that point, when all generated chunks have arrived.
                .concatWith(Flux.defer(() -> finalizeAttempt(context, repairAttempt, llmResponseBuffer.toString(),
                        Duration.ofMillis(Math.max(0L, firstTextMillis.get())), telemetryAdvisor.messageTokens())));
    }

    private Flux<String> finalizeAttempt(GenerationContext context, int repairAttempt, String fullText,
                                               Duration timeToFirstText, TelemetryAdvisor.MessageTokens tokens) {
        // Lazily save files and chat events after generation. subscribeOn runs the blocking
        // MinIO and JPA work on a boundedElastic worker once subscribed. Returns true if files were edited.
        Mono<Boolean> saveChatAndFiles = Mono.fromCallable(() -> finalizeChat(context, fullText, timeToFirstText, tokens))
                .subscribeOn(Schedulers.boundedElastic());

        ChatSessionId chatSessionId = context.chatSession.getChatSessionId();
        // Send SAVING first, then subscribe to saveChatAndFiles. Send BUILDING after persistence succeeds.
        // flatMapMany converts the single Boolean into a Flux of SSE text events.
        return Flux.just(llmResponseParser.platformEvent("status", "SAVING"))
                .concatWith(saveChatAndFiles.flatMapMany(hasFileEdits -> {
                    if (hasFileEdits) {
                        return Flux.just(llmResponseParser.platformEvent("status", "BUILDING"))
                                .concatWith(buildErrorResolverService.build(chatSessionId.getProjectId(), chatSessionId.getUserId())
                                        // One BuildResult can produce a preview URL or multiple repair events.
                                        .flatMapMany(deploymentResult -> handleBuildResult(context, repairAttempt, deploymentResult)));
                    }
                    // Conversation-only answers use MESSAGE with phase "completed" and contain no FILE_EDIT.
                    // An automatic repair without file edits cannot proceed to another build.
                    if (repairAttempt == 0) {
                        context.outcome = Outcome.NO_EDITS;
                        return Flux.empty();
                    }
                    context.outcome = Outcome.BUILD_FAILED;
                    return Flux.just(llmResponseParser.platformEvent("build-failed", "No file changes were produced by the repair."));
                }));
    }

    private Flux<String> handleBuildResult(GenerationContext context, int repairAttempt,
                                                    BuildErrorResolverService.BuildResult deploymentResult) {
        // A non-null preview URL confirms deployment succeeded. The frontend receives it through SSE.
        metrics.buildFinished(repairAttempt, deploymentResult.successful(), deploymentResult.repairable());
        if (deploymentResult.successful()) {
            context.outcome = repairAttempt == 0 ? Outcome.SUCCEEDED : Outcome.REPAIRED;
            return Flux.just(llmResponseParser.platformEvent("preview", deploymentResult.previewUrl()));
        }
        context.outcome = Outcome.BUILD_FAILED;
        // The resolver classifies the error as repairable; also check whether retries remain.
        boolean canAttemptRepair = deploymentResult.repairable() && repairAttempt < MAX_REPAIR_ATTEMPTS;
        // The original chat has already committed. Save a BUILD_ERROR for every failed deployment.
        // Also save a REPAIR event when another attempt is allowed, before asking the model again.
        String deploymentError = llmResponseParser.platformEvent("error", deploymentResult.diagnostics());
        String repairTag = canAttemptRepair ? llmResponseParser.platformEvent("repair", "Automatic build repair attempt " + (repairAttempt + 1)) : "";
        // The frontend renders BUILD_ERROR and REPAIR while streaming and from saved chat history.
        // Use one tag format for persistence and SSE, just like ordinary model events.
        List<ChatEvent> events = llmResponseParser.parseChatEvents(deploymentError + repairTag);
        return Mono.fromRunnable(() -> appendEvents(context, events, 0, 0))
                .subscribeOn(Schedulers.boundedElastic())
                .thenMany(Flux.just(deploymentError))
                .concatWith(Flux.defer(() -> {
                    if (!canAttemptRepair) {
                        return Flux.just(llmResponseParser.platformEvent("build-failed", deploymentResult.diagnostics()));
                    }
                    // A new repair call reuses the original chat and generation context. Its own
                    // file tree and build diagnostics are added once before entering the tool loop.
                    return Flux.just(repairTag,
                                    llmResponseParser.platformEvent("status", "REPAIRING"))
                            .concatWith(Flux.defer(() -> {
                                metrics.repairStarted();
                                return generateAttempt(context, deploymentError, repairAttempt + 1);
                            }))
                            .onErrorResume(error -> {
                                log.error("Automatic repair failed | generationId={}", context.generationId, error);
                                return Flux.just(llmResponseParser.platformEvent("build-failed", "Automatic repair failed."));
                            });
                }));
    }

    private boolean finalizeChat(GenerationContext context, String completeLLMResponse,
                                Duration timeToFirstText, TelemetryAdvisor.MessageTokens tokens) {
        ChatSessionId chatSessionId = context.chatSession.getChatSessionId();
        List<ChatEvent> chatEvents = llmResponseParser.parseChatEvents(completeLLMResponse);
        // Only actual backend build results may create diagnostic and repair events.
        chatEvents.removeIf(event -> event.getType() == ChatEventType.BUILD_ERROR || event.getType() == ChatEventType.REPAIR);
        boolean hasFileEdits = false;
        for (ChatEvent event : chatEvents) {
            if (event.getType() == ChatEventType.FILE_EDIT) {
                projectFileService.saveProjectFile(chatSessionId.getProjectId(), chatSessionId.getUserId(),
                        event.getFilePath(), event.getContent());
                hasFileEdits = true;
            }
        }
        // Null on the first attempt of each generation, even when the chat session already exists.
        // Repairs reuse the saved message IDs and append events to the same conversation turn.
        if (context.assistantMessageId == null) {
            ChatMessage userMessage = ChatMessage.builder().role(MessageRole.USER).chatSession(context.chatSession)
                    .content(context.userPrompt).tokensUsed(tokens.input()).build();
            ChatMessage assistantMessage = ChatMessage.builder().role(MessageRole.ASSISTANT).chatSession(context.chatSession)
                    .content("--ASSISTANT MESSAGE--").tokensUsed(tokens.output()).chatEvents(chatEvents).build();

            // The initial turn owns one THOUGHT event. Later repair events append after it.
            chatEvents.forEach(event -> event.setSequenceOrder(context.nextSequence++));
            if (!completeLLMResponse.isEmpty()) {
                chatEvents.add(ChatEvent.builder().type(ChatEventType.THOUGHT).sequenceOrder(0).tokensUsed(0)
                        .content("Thought for " + timeToFirstText.toSeconds() + "s").build());
            }
            chatEvents.forEach(event -> event.setChatMessage(assistantMessage));
            // Save and commit both messages before attempting any build.
            List<ChatMessage> savedMessages = chatMessageRepository.saveAll(List.of(userMessage, assistantMessage));
            context.userMessageId = savedMessages.get(0).getId();
            context.assistantMessageId = savedMessages.get(1).getId();
        } else {
            // The repair adds events to the existing assistant instead of creating a new chat turn.
            appendEvents(context, chatEvents, tokens.input(), tokens.output());
        }
        return hasFileEdits;
    }

    private void appendEvents(GenerationContext context, List<ChatEvent> events, Integer input, Integer output) {
        // Add events under the existing assistant message and accumulate the turn's token usage.
        // Parsed event order restarts at 1 on each attempt; continue the original message's order.
        events.forEach(event -> event.setSequenceOrder(context.nextSequence++));
        chatService.appendEvents(context.userMessageId, context.assistantMessageId, events, input, output);
    }

    private long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    private ChatSession createChatSessionIfNotExists(Long projectId, Long userId) {
        ChatSessionId chatSessionId = new ChatSessionId(projectId,userId);
        return chatSessionRepository
                .findById(chatSessionId)
                .orElseGet(() -> chatSessionRepository
                        .save(ChatSession.builder().chatSessionId(chatSessionId).build()));
    }
}
