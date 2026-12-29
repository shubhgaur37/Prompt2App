package com.Shubh.Projects.Prompt2App.entity;

import com.Shubh.Projects.Prompt2App.enums.MessageRole;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.List;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
@Entity
@Table(name = "chat_messages")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    // Both columns form one foreign key. name refers to a column in chat_messages
    // and referencedColumnName refers to its matching column in chat_sessions.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumns(
            {
                    @JoinColumn(name = "project_id", referencedColumnName = "project_id", nullable = false),
                    @JoinColumn(name = "user_id", referencedColumnName = "user_id", nullable = false)
            }
    )
    ChatSession chatSession;

    // mappedBy names the Java field ChatEvent.chatMessage that writes chat_message_id.
    // Cascading saves child events, but each event still needs its parent set.
    @OneToMany(fetch = FetchType.LAZY, cascade = CascadeType.ALL, mappedBy = "chatMessage")
    // Like JPQL, @OrderBy uses the Java field sequenceOrder, not the SQL column sequence_order.
    // It sorts events on load. The application assigns their sequence numbers.
    @OrderBy("sequenceOrder ASC")
    List<ChatEvent> chatEvents; // Assistant replies are represented by ordered events.

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    MessageRole role;

    // columnDefinition supplies the SQL type for schema generation. PostgreSQL text
    // allows user prompts longer than the default varchar(255).
    @Column(columnDefinition = "text", nullable = false)
    String content; // User prompt. The NOT NULL constraint also applies to assistant rows.

    // USER includes all input context across tool rounds. ASSISTANT holds total output.
    // Null means at least one call did not report the corresponding count.
    Integer tokensUsed;

    @CreationTimestamp
    Instant createdAt;

    // Repair attempts append events to the existing assistant and update the turn's token totals.
}
