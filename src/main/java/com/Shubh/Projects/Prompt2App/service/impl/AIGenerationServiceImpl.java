package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.llm.AIPromptConfig;
import com.Shubh.Projects.Prompt2App.llm.advisors.FileTreeAdvisor;
import com.Shubh.Projects.Prompt2App.llm.tools.CodeGenerationTools;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.AIGenerationService;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import com.openai.errors.OpenAIServiceException;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.util.Map;
import java.util.regex.Matcher;

@Service
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Slf4j
public class AIGenerationServiceImpl implements AIGenerationService {
    ProjectFileService projectFileService;
    ChatClient chatClient;
    AuthUtil authUtil;
    FileTreeAdvisor fileTreeAdvisor;

    @Override
    @PreAuthorize("@security.canEditProject(#projectId)")
    public Flux<String> streamResponse(String userPrompt, Long projectId) {
        Long userId = authUtil.getCurrentUserId();
        // Create a chat session if not exists
        createChatSessionIfNotExists(projectId, userId);

        // Each call has its own builder. With one subscription, Reactor serializes appends
        // and the background worker reads the result only after completion.
        StringBuilder llmResponseBuffer = new StringBuilder();

        // for file tree advisor
        Map<String, Object> advisorParams = Map.of(
                "userId", userId,
                "projectId", projectId
        );
        CodeGenerationTools codeGenerationTools =  new CodeGenerationTools(projectFileService,projectId);

        return chatClient.prompt()
                .system(AIPromptConfig.SYSTEM_PROMPT)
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
                .doOnNext(llmResponseBuffer::append)
                .doOnComplete(() -> {
                    log.info("Stream Processing Completed ........");
                    Schedulers.boundedElastic().schedule(() ->
                            parseAndSaveProjectFiles(projectId, userId, llmResponseBuffer.toString()));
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

    private void parseAndSaveProjectFiles(Long projectId, Long userId, String content) {

        // Create a single Matcher to retain the current match and search position.
        // Calling matcher(content) repeatedly creates a new Matcher each time,
        // losing the previous match state and causing IllegalStateException
        // ("No match found") when group() is called.
        Matcher matcher = AIPromptConfig.FILE_PATTERN.matcher(content);

        // Each find() advances to the next matching <file> block.
        while (matcher.find()) {

            String filePath = matcher.group(1);    // Captured path attribute
            String fileContent = matcher.group(2); // Complete file contents

            projectFileService.saveProjectFile(projectId, userId, filePath, fileContent);
        }
    }

    private void createChatSessionIfNotExists(Long projectId, Long userId) {

    }
}
