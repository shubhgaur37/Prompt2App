package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.subscription.SubscriptionResponse;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;
import com.Shubh.Projects.Prompt2App.service.SubscriptionService;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Service
public class SubscriptionServiceImpl implements SubscriptionService {
    @Override
    public SubscriptionResponse getCurrentSubscription() {
        return null;
    }

    @Override
    public void activateSubscription(Long userId, Long planId, String subscriptionId, String customerId) {
    }

    @Override
    public void updateSubscription(String subscriptionId, SubscriptionStatus status,
                                   Instant periodStart, Instant periodEnd,
                                   Boolean cancelAtPeriodEnd, Long planId) {


    }

    @Override
    public void renewSubscriptionPeriod(String subscriptionId, Instant periodStart, Instant periodEnd) {

    }

    @Override
    public void markSubscriptionPaymentFailed(String subscriptionId) {

    }

    @Override
    public void cancelSubscription(String subscriptionId) {

    }

    @Override
    public boolean subscriptionExists(String subscriptionId) {
        return false;
    }
}
