package com.Shubh.Projects.Prompt2App.entities;

import com.Shubh.Projects.Prompt2App.enums.MessageRole;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldDefaults;

import java.time.Instant;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
public class ChatMessage {
    Long id;
    String content;

    MessageRole role;

    String toolCalls; // JSON array of Tools Called

    Integer tokensUsed;

    Instant createdAt;
}
