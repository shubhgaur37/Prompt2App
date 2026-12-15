package com.Shubh.Projects.Prompt2App.controller;

import com.Shubh.Projects.Prompt2App.dto.subscription.*;
import com.Shubh.Projects.Prompt2App.service.PaymentProcessor;
import com.Shubh.Projects.Prompt2App.service.PlanService;
import com.Shubh.Projects.Prompt2App.service.SubscriptionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class BillingController {
    final PlanService planService;
    final SubscriptionService subscriptionService;
    final PaymentProcessor paymentProcessor;

    @Value("${stripe.webhook.secret}")
    String webhookSecret;

    @GetMapping("/api/plans")
    public ResponseEntity<List<PlanResponse>> getAllPlans() {
        return ResponseEntity.ok(planService.getAllActivePlans());
    }

    @GetMapping("/api/me/subscription")
    public ResponseEntity<SubscriptionResponse> getMySubscription() {
        return ResponseEntity.ok(subscriptionService.getActiveSubscription());
    }

    // Making payment gateways agnostic to payment provider
    @PostMapping("/api/payments/checkout")
    public ResponseEntity<CheckoutResponse> createCheckoutResponse(@RequestBody CheckoutRequest request) {
        // not creating anything in the database currently
        return ResponseEntity.ok(paymentProcessor.createCheckoutSessionUrl(request));
    }

    @PostMapping("/api/payments/portal")
    public ResponseEntity<PortalResponse> openCustomerPortal() {
        return ResponseEntity.ok(paymentProcessor.openCustomerPortal());
    }

    @PostMapping("/webhooks/payments")
    public ResponseEntity<Void> handlePaymentWebhooks(HttpServletRequest request) {
        // Extract raw payload, verify cryptographic signature, and process payment events
        // Long-running tasks should be offloaded to a background queue to respond within gateway timeouts
        paymentProcessor.handlePaymentWebhookEvents(request);

        // Return HTTP 200 OK to acknowledge event delivery and prevent payment provider retries
        return ResponseEntity.ok().build();
    }

}
