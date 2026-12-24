package com.Shubh.Projects.Prompt2App.dto.chat;

import com.Shubh.Projects.Prompt2App.enums.ChatEventType;

public record ChatEventResponse(
        Long id,
        ChatEventType type,
        Integer sequenceOrder,
        String content,
        String filePath, // NULL unless FILE_EDIT
        String metadata,
        Integer tokensUsed
) {
}
