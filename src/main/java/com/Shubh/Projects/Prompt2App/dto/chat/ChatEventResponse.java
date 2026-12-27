package com.Shubh.Projects.Prompt2App.dto.chat;

import com.Shubh.Projects.Prompt2App.enums.ChatEventType;

public record ChatEventResponse(
        Long id,
        ChatEventType type,
        Integer sequenceOrder,
        String content,
        String filePath, // File being edited or identified in an error, when available.
        String metadata,
        Integer tokensUsed
) {
}
