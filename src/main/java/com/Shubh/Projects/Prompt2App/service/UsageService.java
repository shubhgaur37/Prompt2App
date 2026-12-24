package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.subscription.PlanLimitsResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.UsageTodayResponse;

public interface UsageService {

    UsageTodayResponse getTodayUsageOfUser(Long userId, Long projectId);

    PlanLimitsResponse getCurrentSubscriptionLimitsOfUser(Long userId);
}
