package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.chat.ChatResponse;
import com.Shubh.Projects.Prompt2App.entity.ChatEvent;

import java.util.List;

public interface ChatService {
    List<ChatResponse> getProjectChatHistory(Long projectId);

    // Internal operation for an already authorized generation and its saved message IDs.
    void appendEvents(Long userMessageId, Long assistantMessageId, List<ChatEvent> events,
                      Integer inputTokens, Integer outputTokens);
}
