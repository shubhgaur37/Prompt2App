package com.Shubh.Projects.Prompt2App.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldDefaults;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
@Entity
@Table(name = "chat_sessions")
public class ChatSession {
    // The two IDs form one primary key, so each user has one chat per project.
    @EmbeddedId
    ChatSessionId chatSessionId;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    Instant createdAt;

    // Adding a ChatMessage alone does not update this timestamp.
    @UpdateTimestamp
    Instant updatedAt;

    Instant deletedAt; // Soft deletion keeps the key reserved for this user and project.
}
