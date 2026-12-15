package com.Shubh.Projects.Prompt2App.entity;


import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Embeddable
@FieldDefaults(level = AccessLevel.PRIVATE)
public class ChatSessionId {
    @Column(name = "project_id")
    Long projectId;

    @Column(name = "user_id")
    Long userId;
}
