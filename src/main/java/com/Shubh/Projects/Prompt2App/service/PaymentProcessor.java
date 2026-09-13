package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutRequest;
import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.PortalResponse;

public interface PaymentProcessor {
    CheckoutResponse createCheckoutSessionUrl(CheckoutRequest request);
    PortalResponse openCustomerPortal();
    String handlePaymentWebhookEvents(String payload, String signatureHeader);
}
