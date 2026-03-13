package com.Shubh.Projects.Prompt2App.entities;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldDefaults;

import java.time.Instant;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
public class ChatSession {
    Project project;
    User user;
    String title;

    Instant createdAt;
    Instant updatedAt;
    Instant deletedAt; // soft delete
}
