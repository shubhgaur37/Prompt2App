package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutRequest;
import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.PortalResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.SubscriptionResponse;
import com.Shubh.Projects.Prompt2App.service.SubscriptionService;
import org.springframework.stereotype.Service;

@Service
public class SubscriptionServiceImpl implements SubscriptionService {
    @Override
    public SubscriptionResponse getCurrentSubscription(Long userId) {
        return null;
    }

    @Override
    public CheckoutResponse createCheckoutSessionUrl(CheckoutRequest request, Long userId) {
        return null;
    }

    @Override
    public PortalResponse openCustomerPortal(Long userId) {
        return null;
    }
}
