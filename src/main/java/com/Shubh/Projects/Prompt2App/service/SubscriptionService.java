package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.subscription.SubscriptionResponse;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;

import java.time.Instant;

public interface SubscriptionService {
    SubscriptionResponse getActiveSubscription();

    void activateSubscription(Long userId, Long planId, String subscriptionId);

    void updateSubscription(String subscriptionId, SubscriptionStatus status,
                            Instant periodStart, Instant periodEnd,
                            Boolean cancelAtPeriodEnd, Long planId);

    void renewSubscriptionPeriod(String subscriptionId, Instant periodStart, Instant periodEnd);

    void markSubscriptionPaymentFailed(String subscriptionId);

    void cancelSubscription(String subscriptionId);

    boolean subscriptionExists(String subscriptionId);

    boolean canCreateNewProject();
}
