package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.entity.ChatMessage;
import com.Shubh.Projects.Prompt2App.entity.ChatEvent;
import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.entity.ChatSessionId;
import com.Shubh.Projects.Prompt2App.mapper.ChatMapper;
import com.Shubh.Projects.Prompt2App.repository.ChatMessageRepository;
import com.Shubh.Projects.Prompt2App.repository.ChatEventRepository;
import com.Shubh.Projects.Prompt2App.repository.ChatSessionRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.ChatService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import com.Shubh.Projects.Prompt2App.dto.chat.ChatResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@Service
public class ChatServiceImpl implements ChatService {
    ChatMessageRepository chatMessageRepository;
    ChatEventRepository chatEventRepository;
    ChatSessionRepository chatSessionRepository;
    AuthUtil authUtil;
    ChatMapper chatMapper;

    @Transactional(readOnly = true)
    @PreAuthorize("@security.canViewProject(#projectId)")
    public List<ChatResponse> getProjectChatHistory(Long projectId) {
        Long userId = authUtil.getCurrentUserId();

        ChatSession chatSession = chatSessionRepository.getReferenceById(
                new ChatSessionId(projectId, userId)
        );

        List<ChatMessage> chatMessageList = chatMessageRepository.findByChatSession(chatSession);

        return chatMapper.toListOfChatResponse(chatMessageList);
    }

    @Override
    @Transactional
    // Append new events under the existing assistant message and accumulate input/output token usage.
    // Fixing a browser runtime error starts a new generation, which may itself need automatic build repair.
    public void appendEvents(Long userMessageId, Long assistantMessageId, List<ChatEvent> events,
                             Integer inputTokens, Integer outputTokens) {
        ChatMessage userMessage = chatMessageRepository.findById(userMessageId).orElseThrow();
        ChatMessage assistantMessage = chatMessageRepository.findById(assistantMessageId).orElseThrow();
        // Insert only the new events, without merging the assistant's old event collection.
        events.forEach(event -> event.setChatMessage(assistantMessage));
        chatEventRepository.saveAll(events);
        userMessage.setTokensUsed(add(userMessage.getTokensUsed(), inputTokens));
        assistantMessage.setTokensUsed(add(assistantMessage.getTokensUsed(), outputTokens));
    }

    private Integer add(Integer previous, Integer current) {
        return previous == null || current == null ? null : previous + current;
    }
}
