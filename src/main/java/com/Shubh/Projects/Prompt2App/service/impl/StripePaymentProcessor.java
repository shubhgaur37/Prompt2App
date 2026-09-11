package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutRequest;
import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.PortalResponse;
import com.Shubh.Projects.Prompt2App.service.PaymentProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;


@Service
@RequiredArgsConstructor
public class StripePaymentProcessor implements PaymentProcessor {
    @Override
    public CheckoutResponse createCheckoutSessionUrl(CheckoutRequest request) {
        return null;
    }

    @Override
    public PortalResponse openCustomerPortal() {
        return null;
    }
}
