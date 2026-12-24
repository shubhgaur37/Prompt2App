package com.Shubh.Projects.Prompt2App.entity;

import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.time.Instant;
import java.util.UUID;

// One row per model invocation. Tool rounds share the same generation ID.
@Entity
@Table(name = "usage_logs", indexes = @Index(name = "idx_usage_user_time", columnList = "user_id, created_at"),
        uniqueConstraints = @UniqueConstraint(columnNames = {"generation_id", "invocation_order"}))
@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumns({
            @JoinColumn(name = "project_id", referencedColumnName = "project_id", nullable = false),
            @JoinColumn(name = "user_id", referencedColumnName = "user_id", nullable = false)
    })
    ChatSession chatSession;

    @Column(name = "generation_id", nullable = false)
    UUID generationId;
    String traceId;
    @Column(name = "invocation_order", nullable = false)
    int invocationOrder;
    String model;
    // OpenAI's unique ID for this model response. It can be null if the call
    // fails before we receive response metadata.
    String responseId;

    // Cached tokens are already included in promptTokens. Null means unreported.
    Integer promptTokens;
    Integer completionTokens;
    Integer totalTokens;
    // Treating missing cache measurements as zero can bias the cache-read ratio downward.
    Long cachedTokens;
    Long cacheWriteTokens;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    Status status;
    @Column(name = "created_at", nullable = false)
    Instant createdAt;

    // COMPLETED means the model stream ended normally. It doesn't guarantee
    // that the generated application compiles or works correctly.
    public enum Status { COMPLETED, FAILED, CANCELLED }
}
