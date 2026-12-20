package com.Shubh.Projects.Prompt2App.dto.chat;

import com.Shubh.Projects.Prompt2App.entity.ChatEvent;
import com.Shubh.Projects.Prompt2App.entity.ChatSession;
import com.Shubh.Projects.Prompt2App.enums.MessageRole;
import jakarta.persistence.*;
import lombok.Builder;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.List;

public record ChatResponse(
    Long id,
    List<ChatEventResponse> chatEvents,
    MessageRole role,
    String content,
    Integer tokensUsed,
    Instant createdAt
){}