package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.UsageLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;

public interface UsageLogRepository extends JpaRepository<UsageLog, Long> {

    // A member interface declared inside an interface is implicitly public and static.
    // Spring Data creates a projection proxy for the aggregate row. Each query alias
    // supplies a getter (e.g. "as calls" -> getCalls()) without loading UsageLog entities.
    interface Totals {
        long getCalls();
        long getReportedCalls();
        long getTokensUsed();
        Long getPromptTokens();
        Long getCompletionTokens();
        Long getCachedTokens();
        Long getCacheWriteTokens();
        long getCacheReportedCalls();
        Long getPairedCachedTokens();
        Long getPairedPromptTokens();

        // Use the same calls for both sums. A reported zero is a real cache miss.
        default Double getCacheReadRatio() {
            Long input = getPairedPromptTokens();
            return input == null || input == 0 ? null : getPairedCachedTokens().doubleValue() / input;
        }
    }

    // Sum provider-reported tokens across model calls to track daily usage against the user's plan.
    // If reportedCalls < calls, the daily total is incomplete.
    // ChatEvent estimates show how output is split between code and explanations.
    // Adding them to daily usage would count the same output twice.
    // Include soft-deleted projects. Otherwise, users could delete projects to reduce their
    // recorded daily consumption. COUNT(field) skips missing measurements.
    //
    // Pass the IDs separately because a ChatSession always identifies one user and one project.
    // Leave projectId null to total the user's daily usage across all projects.
    // Supply projectId to see usage for that user's chat session in one project.
    @Query("""
            select count(u) as calls, count(u.totalTokens) as reportedCalls,
                   coalesce(sum(u.totalTokens), 0) as tokensUsed,
                   sum(u.promptTokens) as promptTokens, sum(u.completionTokens) as completionTokens,
                   sum(u.cachedTokens) as cachedTokens, sum(u.cacheWriteTokens) as cacheWriteTokens,
                   count(u.cachedTokens) as cacheReportedCalls,
                   sum(case when u.promptTokens is not null then u.cachedTokens else null end) as pairedCachedTokens,
                   sum(case when u.cachedTokens is not null then u.promptTokens else null end) as pairedPromptTokens
            from UsageLog u
            where u.chatSession.chatSessionId.userId = :userId
              and (:projectId is null or u.chatSession.chatSessionId.projectId = :projectId)
              and u.createdAt >= :start and u.createdAt < :end
            """)
    Totals totals(Long userId, Long projectId, Instant start, Instant end);
}
