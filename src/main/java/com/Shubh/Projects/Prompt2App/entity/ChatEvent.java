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
public class ChatEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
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

    String filePath; // NULL unless FILE_EDIT

    // PostgreSQL stores this as plain text, so it does not validate any JSON stored here.
    @Column(columnDefinition = "text")
    String metadata;
}
