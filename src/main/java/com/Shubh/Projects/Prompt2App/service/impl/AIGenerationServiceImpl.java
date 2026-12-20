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
import com.Shubh.Projects.Prompt2App.llm.tools.CodeGenerationTools;
import com.Shubh.Projects.Prompt2App.repository.ChatMessageRepository;
import com.Shubh.Projects.Prompt2App.repository.ChatSessionRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.AIGenerationService;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import com.openai.errors.OpenAIServiceException;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

@Service
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Slf4j
public class AIGenerationServiceImpl implements AIGenerationService {
    ChatSessionRepository chatSessionRepository;
    ProjectFileService projectFileService;
    ChatClient chatClient;
    AuthUtil authUtil;
    FileTreeAdvisor fileTreeAdvisor;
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

        // for file tree advisor
        Map<String, Object> advisorParams = Map.of(
                "userId", userId,
                "projectId", projectId
        );
        CodeGenerationTools codeGenerationTools = new CodeGenerationTools(projectFileService, projectId);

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

        return chatClient.prompt()
                // Spring AI sends the first system message as top-level instructions,
                // which GPT-6.2+ bills uncached. The next becomes a cacheable message.
                .system("Follow the developer instructions.")
                .messages(new SystemMessage(AIPromptConfig.SYSTEM_PROMPT))
                .user(userPrompt)
                .tools(codeGenerationTools)
                .advisors(advisorSpec -> advisorSpec
                        .params(advisorParams)
                        .advisors(fileTreeAdvisor))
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
                    }
                    llmResponseBuffer.append(content);
                })
                .doOnComplete(() -> {
                    log.info("Stream Processing Completed ........");
                    Duration timeToFirstText = Duration.ofNanos(Math.max(0L, firstTextNanos.get()));

                    Schedulers.boundedElastic().schedule(() ->
                            finalizeChat(chatSession, llmResponseBuffer.toString(), userPrompt, timeToFirstText));
                })
                // Streaming can wrap the SDK error in a CompletionException.
                .doOnError(error -> {
                    if (NestedExceptionUtils.getMostSpecificCause(error) instanceof OpenAIServiceException ex) {
                        log.error("AI streaming failed for project {}: {}", projectId, ex.body(), error);
                    } else {
                        log.error("AI streaming failed for project {}", projectId, error);
                    }
                });
    }

    private void finalizeChat(ChatSession chatSession, String completeLLMResponse, String userPrompt, Duration timeToFirstText) {

        ChatSessionId chatSessionId = chatSession.getChatSessionId();
        List<ChatEvent> chatEventList = llmResponseParser.parseChatEvents(completeLLMResponse);

        // create a user message, events only saved for assistant message
        ChatMessage userMessage = ChatMessage.builder()
                .role(MessageRole.USER)
                .chatSession(chatSession)
                .content(userPrompt)
                .build();

        // create assistant message
        ChatMessage assistantMessage = ChatMessage.builder()
                .role(MessageRole.ASSISTANT)
                .chatEvents(chatEventList)
                .chatSession(chatSession)
                .content("--ASSISTANT MESSAGE--")
                .build();

        // THOUGHT is a UI estimate of the initial wait. A metadata-only stream has no first text.
        // Parsed events start at 1, so @OrderBy loads this event first even though we append it at the end of list
        if (!completeLLMResponse.isEmpty()) {
            chatEventList.add(ChatEvent.builder()
                    .type(ChatEventType.THOUGHT)
                    .content("Thought for " + timeToFirstText.toSeconds() + "s")
                    .sequenceOrder(0)
                    .build());
        }

        for (ChatEvent chatEvent : chatEventList) {
            if (chatEvent.getType() == ChatEventType.FILE_EDIT) {
                projectFileService.saveProjectFile(chatSessionId.getProjectId(), chatSessionId.getUserId(),
                        chatEvent.getFilePath(), chatEvent.getContent());
            }
            // Cascading persists the events, but each event owns its message foreign key.
            chatEvent.setChatMessage(assistantMessage);
        }

        // Save both messages in one transaction. Saving the cascaded events again
        // previously caused Hibernate to SELECT each detached event for a merge.
        chatMessageRepository.saveAll(List.of(userMessage, assistantMessage));
    }

    private ChatSession createChatSessionIfNotExists(Long projectId, Long userId) {
        ChatSessionId chatSessionId = new ChatSessionId(projectId,userId);
        return chatSessionRepository
                .findById(chatSessionId)
                .orElseGet(() -> chatSessionRepository
                        .save(ChatSession.builder().chatSessionId(chatSessionId).build()));
    }
}
