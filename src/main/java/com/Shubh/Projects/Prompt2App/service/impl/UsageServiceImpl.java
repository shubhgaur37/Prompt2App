package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.subscription.PlanLimitsResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.UsageTodayResponse;
import com.Shubh.Projects.Prompt2App.service.UsageService;
import com.Shubh.Projects.Prompt2App.service.TelemetryService;
import com.Shubh.Projects.Prompt2App.entity.Subscription;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;
import com.Shubh.Projects.Prompt2App.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageServiceImpl implements UsageService {
    private final TelemetryService telemetryService;
    private final SubscriptionRepository subscriptionRepository;

    @Override
    public UsageTodayResponse getTodayUsageOfUser(Long userId, Long projectId) {
        var totals = telemetryService.today(userId, projectId);
        var limits = getCurrentSubscriptionLimitsOfUser(userId);
        Integer limit = Boolean.TRUE.equals(limits.unlimitedAi()) ? null : limits.maxTokensPerDay();
        return new UsageTodayResponse(totals.getTokensUsed(), limit, null, null,
                totals.getPromptTokens(), totals.getCompletionTokens(), totals.getCachedTokens(),
                totals.getCacheWriteTokens(), totals.getCalls(), totals.getReportedCalls(),
                totals.getCacheReportedCalls(), totals.getCacheReadRatio());
    }

    @Override
    public PlanLimitsResponse getCurrentSubscriptionLimitsOfUser(Long userId) {
        return subscriptionRepository.findFirstByUserIdAndStatusIn(userId,
                        Set.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.TRIAL, SubscriptionStatus.PAST_DUE))
                .map(Subscription::getPlan)
                .map(plan -> new PlanLimitsResponse(plan.getName(), plan.getMaxTokensPerDay(),
                        plan.getMaxProjects(), plan.getUnlimitedAi()))
                .orElseGet(() -> new PlanLimitsResponse("Free", null, 1, false));
    }
}
