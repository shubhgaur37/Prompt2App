package com.Shubh.Projects.Prompt2App.dto.subscription;

public record UsageTodayResponse(
        long tokensUsed,
        Integer tokensLimit,
        Integer previewsRunning,
        Integer previewsLimit,
        Long promptTokens,
        Long completionTokens,
        Long cachedTokens,
        Long cacheWriteTokens,
        long calls,
        long reportedCalls,
        long cacheReportedCalls,
        Double cacheReadRatio // Fraction from 0 to 1, null when no paired input is available.
) {

}
