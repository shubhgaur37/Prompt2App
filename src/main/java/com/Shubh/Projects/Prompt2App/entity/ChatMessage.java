package com.Shubh.Projects.Prompt2App.entity;

import com.Shubh.Projects.Prompt2App.enums.MessageRole;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
@Entity
@Table(name = "chat_messages")
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    // Many messages share one session, identified by the (project_id, user_id) pair.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumns(
            {
                    @JoinColumn(name = "project_id", referencedColumnName = "project_id", nullable = false),
                    @JoinColumn(name = "user_id", referencedColumnName = "user_id", nullable = false)
            }
    )
    ChatSession chatSession;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    MessageRole role; // USER, ASSISTANT

    @Column(columnDefinition = "text", nullable = false)
    String content;

//    String toolCalls; // JSON array of Tools Called

    Integer tokensUsed = 0;

    @CreationTimestamp
    Instant createdAt;

    // Messages are append-only.
}
