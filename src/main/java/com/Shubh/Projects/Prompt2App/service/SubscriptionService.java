package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutRequest;
import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.PortalResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.SubscriptionResponse;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;

import java.time.Instant;

public interface SubscriptionService {
    SubscriptionResponse getCurrentSubscription();

    void activateSubscription(Long userId, Long planId, String subscriptionId, String customerId);

    void updateSubscription(String subscriptionId, SubscriptionStatus status,
                            Instant periodStart, Instant periodEnd,
                            Boolean cancelAtPeriodEnd, Long planId);

    void renewSubscriptionPeriod(String subscriptionId, Instant periodStart, Instant periodEnd);

    void markSubscriptionPaymentFailed(String subscriptionId);

    void cancelSubscription(String subscriptionId);

    boolean subscriptionExists(String subscriptionId);
}
