package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.chat.ChatResponse;

import java.util.List;

public interface ChatService {
    List<ChatResponse> getProjectChatHistory(Long projectId);
}
