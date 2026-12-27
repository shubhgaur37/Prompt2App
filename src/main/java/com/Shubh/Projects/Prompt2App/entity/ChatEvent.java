package com.Shubh.Projects.Prompt2App.entity;

import com.Shubh.Projects.Prompt2App.enums.ChatEventType;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
@Entity
@Table(name = "chat_events")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChatEvent {

    // IDENTITY forced an immediate INSERT for each event to get its generated ID.
    // A sequence lets Hibernate assign IDs before flushing and batch the inserts.
    // allocationSize reserves IDs in blocks of 25, independently of the JDBC batch size.
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "chat_event_gen")
    @SequenceGenerator(name = "chat_event_gen", sequenceName = "chat_event_seq", allocationSize = 25)
    Long id;

    // This side writes the foreign key. The naming strategy derives chat_message_id
    // from the chatMessage field and the referenced message's id.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(nullable = false)
    ChatMessage chatMessage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    ChatEventType type;

    // Assign the position within this message as events arrive.
    @Column(nullable = false)
    Integer sequenceOrder;

    @Column(columnDefinition = "text")
    String content;

    String filePath; // File being edited or identified in an error, when available.

    // Local estimate for the event body only. Never add it to provider usage.
    Integer tokensUsed;

    // Can store a message phase, tool arguments or repair details such as attempt number.
    // PostgreSQL stores this as plain text, so it does not validate any JSON stored here.
    @Column(columnDefinition = "text")
    String metadata;
}
