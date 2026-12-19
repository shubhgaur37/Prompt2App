package com.Shubh.Projects.Prompt2App.llm.advisors;

import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Stateless: only the service dependency is shared. Each invocation keeps its
// project ID, file tree and messages in local variables, so requests stay isolated.
@Component
@Slf4j
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class FileTreeAdvisor implements StreamAdvisor {
    ProjectFileService projectFileService;

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest chatClientRequest, StreamAdvisorChain streamAdvisorChain) {
        // AIGenerationServiceImpl supplies projectId as a Long. Advisor context stays in Java
        // even though the map declares its values as Object.
        Map<String, Object> llmContext = chatClientRequest.context();
        if (!(llmContext.get("projectId") instanceof Long projectId)) {
            throw new IllegalArgumentException("Missing or invalid projectId in advisor context");
        }

        ChatClientRequest augmentedChatClientRequest = augmentRequestWithFileTree(chatClientRequest, projectId);

        return streamAdvisorChain.nextStream(augmentedChatClientRequest);
    }


    private ChatClientRequest augmentRequestWithFileTree(ChatClientRequest chatClientRequest, Long projectId) {
        // Previously this advisor ran inside the tool loop and kept only SYSTEM and USER messages.
        // Dropping the ASSISTANT tool request and its TOOL result made the model request the same files again.
        List<Message> messageList = new ArrayList<>(chatClientRequest.prompt().getInstructions());
        String fileTreeContext = "-------------File Tree Context-------------\n" +
                projectFileService.getFileTree(projectId);

        SystemMessage fileTreeMessage = new SystemMessage(fileTreeContext);
        if (!messageList.isEmpty() && messageList.getFirst().getMessageType() == MessageType.SYSTEM) {
            messageList.add(1, fileTreeMessage); // Immediately after the system prompt.
        } else {
            messageList.addFirst(fileTreeMessage);
        }

        Prompt finalPrompt = new Prompt(messageList, chatClientRequest.prompt().getOptions());

        // mutate() preserves llmContext for downstream advisors, so only the prompt needs replacing.
        return chatClientRequest.mutate().prompt(finalPrompt).build();
    }

    @Override
    public String getName() {
        return "FileTreeContextAdvisor";
    }

    @Override
    public int getOrder() {
        // Run once before the tool loop. Downstream advisors run again after each tool call.
        return ToolCallingAdvisor.DEFAULT_ORDER - 1;
    }
}
