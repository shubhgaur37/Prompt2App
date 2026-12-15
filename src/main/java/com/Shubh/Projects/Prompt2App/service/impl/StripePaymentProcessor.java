package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutRequest;
import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.PortalResponse;
import com.Shubh.Projects.Prompt2App.entity.Plan;
import com.Shubh.Projects.Prompt2App.entity.User;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;
import com.Shubh.Projects.Prompt2App.errors.BadRequestException;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.repository.PlanRepository;
import com.Shubh.Projects.Prompt2App.repository.SubscriptionRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.PaymentProcessor;
import com.Shubh.Projects.Prompt2App.service.SubscriptionService;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.exception.StripeException;
import com.stripe.model.*;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;
import com.stripe.param.checkout.SessionCreateParams;
import jakarta.servlet.http.HttpServletRequest;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;


@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
@Slf4j
public class StripePaymentProcessor implements PaymentProcessor {
    final AuthUtil authUtil;
    final SubscriptionService subscriptionService;
    final PlanRepository planRepository;
    final UserRepository userRepository;
    final SubscriptionRepository subscriptionRepository;

    @Value("${client.url}")
    String frontendUrl;

    @Value("${stripe.webhook.secret}")
    String webhookSecret;

    @Override
    public CheckoutResponse createCheckoutSessionUrl(CheckoutRequest request) {
        // check if plan id exists in DB
        Plan plan = planRepository.findById(request.planId())
                .orElseThrow(() -> new ResourceNotFoundException("Plan", request.planId().toString()));

        Long userId = authUtil.getCurrentUserId();
        User user = getUser(userId);
        // validate for an active subscription in DB
        validateCanInitiateCheckout(user);

        SessionCreateParams.Builder params = SessionCreateParams.builder()
                .addLineItem(SessionCreateParams.LineItem.builder().setPrice(plan.getStripePriceId()).setQuantity(1L).build())
                .setMode(SessionCreateParams.Mode.SUBSCRIPTION)
                .setSubscriptionData(SessionCreateParams.SubscriptionData.builder()
                        .setBillingMode(SessionCreateParams.SubscriptionData.BillingMode.builder()
                                .setType(SessionCreateParams.SubscriptionData.BillingMode.Type.FLEXIBLE).build()
                        ).build())
                // redirect to frontend url
                .setSuccessUrl(frontendUrl + "/success.html?session_id={CHECKOUT_SESSION_ID}")
                .setCancelUrl(frontendUrl + "/cancel.html")
                // putting metadata that comes when the webhook is called from Stripe
                // helps in identifying who initiated the payment
                .putMetadata("user_id", userId.toString())
                .putMetadata("plan_id", plan.getId().toString());

        try {
            if (user.hasStripeCustomerID()) {
                params.setCustomer(user.getStripeCustomerId());
            } else {
                // should be a valid email
                params.setCustomerEmail(user.getUsername());
                // we will populate the stripe customer id later when we receive a successful
                // webhook request
            }

            // API call to stripe server
            Session session = Session.create(params.build());
            // return session url for redirecting user
            return new CheckoutResponse(session.getUrl());
        } catch (StripeException e) {
            throw new RuntimeException(e);
        }

    }

    @Override
    public PortalResponse openCustomerPortal() {
        Long userId = authUtil.getCurrentUserId();
        User user = getUser(userId);
        String stripeCustomerId = user.getStripeCustomerId();
        if (stripeCustomerId == null || stripeCustomerId.isEmpty()) {
            throw new BadRequestException("User does not have a Stripe Customer ID");
        }

        try {
            var portalSession = com.stripe.model.billingportal.Session.create(
                    com.stripe.param.billingportal.SessionCreateParams.builder()
                            .setCustomer(stripeCustomerId)
                            .setReturnUrl(frontendUrl) // redirect to frontend
                            .build()
            );
            // Adding Customer Portal Url
            return new PortalResponse(portalSession.getUrl());
        } catch (StripeException e) {
            throw new RuntimeException(e);
        }


    }

    @Override
    public void handlePaymentWebhookEvents(HttpServletRequest request) {
        String payload;
        String sigHeader;

        // 1. Read the raw request body without altering whitespace or line breaks
        // Preserving raw bytes is strictly required for cryptographic signature verification
        try {
            payload = StreamUtils.copyToString(request.getInputStream(), StandardCharsets.UTF_8);
            sigHeader = request.getHeader("Stripe-Signature");
        } catch (IOException e) {
            log.error("Failed to read webhook payload stream: {}", e.getMessage());
            throw new IllegalArgumentException("Invalid payload stream", e);
        }

        // 2. Validate cryptographic signature against the secret
        Event event;
        try {
            event = Webhook.constructEvent(payload, sigHeader, webhookSecret);
        } catch (SignatureVerificationException e) {
            log.error("Stripe webhook signature verification failed: {}", e.getMessage());
            // Throws exception that resolves to HTTP 400 (Client Error) to avoid Stripe retries on bad requests
            throw new IllegalArgumentException("Invalid Stripe signature", e);
        }

        String eventType = event.getType();

        // 3. Deserialize the Stripe payload object
        EventDataObjectDeserializer deserializer = event.getDataObjectDeserializer();
        StripeObject stripeObject = null;

        if (deserializer.getObject().isPresent()) {
            // Standard deserialization successful
            stripeObject = deserializer.getObject().get();
        } else {
            // Fallback for API version mismatches or unrecognized schema changes
            try {
                stripeObject = deserializer.deserializeUnsafe();
            } catch (Exception e) {
                log.error("CRITICAL: Unsafe deserialization threw exception for event ID: {}. Event Type: {}. Raw Payload: {}",
                        event.getId(), eventType, event.toJson(), e);
                throw new IllegalStateException("Deserialization failed for event " + event.getId(), e);
            }

            // Null check placed OUTSIDE the try-catch block to prevent double-logging
            if (stripeObject == null) {
                log.error("CRITICAL: Unsafe deserialization yielded null for event ID: {}. Event Type: {}. Raw Payload: {}",
                        event.getId(), eventType, event.toJson());
                throw new IllegalStateException("Deserialization yielded null for event " + event.getId());
            }
        }

        log.debug("Handling stripe event: {}", eventType);

        // 4. Safely extract metadata from compatible event objects
        Map<String, String> metadata = extractMetadata(stripeObject);

        // 5. Dispatch events to domain operations based on subscription lifecycle
        // Unhandled exceptions bubble up to trigger HTTP 500 for Stripe-level retries
        switch (eventType) {
            case "checkout.session.completed" ->
                    handleCheckoutSessionCompleted((Session) stripeObject, metadata); // one-time, on checkout completed

            case "customer.subscription.updated" ->
                    handleCustomerSubscriptionUpdated((Subscription) stripeObject); // when user cancels, upgrades or any updates

            case "customer.subscription.deleted" ->
                    handleCustomerSubscriptionDeleted((Subscription) stripeObject);// when subscription ends, revoke the access

            case "invoice.paid" -> handleInvoicePaid((Invoice) stripeObject); // when invoice is paid

            case "invoice.payment_failed" ->
                    handleInvoicePaymentFailed((Invoice) stripeObject); // when invoice is not paid, mark as PAST_DUE

            default -> log.debug("Ignoring unhandled event type: {}", eventType);
        }
    }

    /**
     * Handles checkout.session.completed event.
     * Guaranteed non-null Session object by caller.
     * <p>
     * NOTE ON TRANSACTIONALITY:
     * This method is intentionally NOT annotated with @Transactional.
     * 1. Self-Invocation Bypass: Private/internal method calls bypass Spring's AOP proxies,
     * making @Transactional inactive here anyway.
     * 2. Resource Protection: Keeping the webhook orchestrator non-transactional avoids holding
     * open DB connections during HTTP stream reading, signature verification, and parsing.
     * 3. Atomicity & Rollback: Database mutations (including updating user.stripeCustomerId) are
     * delegated to SubscriptionService.activateSubscription(), which runs inside a single
     *
     * @Transactional boundary. If an error occurs, the entire state rolls back atomically,
     * triggering an HTTP 500 response for Stripe to retry safely.
     */
    private void handleCheckoutSessionCompleted(Session session, Map<String, String> metadata) {
        String userIdStr = metadata.get("user_id");
        String planIdStr = metadata.get("plan_id");

        // Guard against missing metadata (e.g. manual dashboard checkouts or CLI triggers without flags)
        if (userIdStr == null || planIdStr == null) {
            log.warn("Checkout Session ID {} missing required metadata (user_id/plan_id). Acknowledging 200 OK.", session.getId());
            return;
        }

        // 2. Safe parsing of numeric IDs
        Long userId;
        Long planId;
        try {
            userId = Long.parseLong(userIdStr);
            planId = Long.parseLong(planIdStr);
        } catch (NumberFormatException e) {
            log.error("Invalid user_id [{}] or plan_id [{}] format in session metadata for Session ID: {}",
                    userIdStr, planIdStr, session.getId(), e);
            // Return without throwing to prevent Stripe from retrying invalid data
            return;
        }

        String subscriptionId = session.getSubscription();
        String customerId = session.getCustomer();

        if (subscriptionId == null || customerId == null) {
            log.warn("Checkout Session ID {} missing subscriptionId or customerId.", session.getId());
            return;
        }

        // set stripe customer id for customer record in db
        User user = getUser(userId);
        if (user.getStripeCustomerId() == null) {
            user.setStripeCustomerId(customerId);
            userRepository.save(user);
        }

        // Delegate ALL atomic database updates (User & Subscription) to domain layer
        subscriptionService.activateSubscription(userId, planId, subscriptionId);
    }

    /**
     * Handles customer.subscription.updated event.
     * Guaranteed non-null Subscription object by caller.
     */
    private void handleCustomerSubscriptionUpdated(Subscription subscription) {
        String subscriptionId = subscription.getId();
        if (subscriptionId == null) {
            log.error("Received customer.subscription.updated with missing subscription ID.");
            return; // Missing ID is a permanent bad payload -> 200 OK (no retry)
        }


        SubscriptionStatus status = mapStripeStatusToEnum(subscription.getStatus());

        if (status == null) {
            log.warn("Unknown status '{}' for subscription {}", subscription.getStatus(), subscriptionId);
            return;
        }

        SubscriptionItem item = subscription.getItems().getData().getFirst();

        //check null in subscription service code
        Instant periodStart = toInstant(item.getCurrentPeriodStart());
        Instant periodEnd = toInstant(item.getCurrentPeriodEnd());
        Long planId = resolvePlanId(item.getPrice());
        // Handles both admin and portal cancellation paths while guarding against NPEs:
        // 1. Boolean.TRUE.equals prevents a NullPointerException if getCancelAtPeriodEnd() is null.
        //    (A raw `subscription.getCancelAtPeriodEnd() || ...` crashes because `null || ...` fails to unbox).
        // 2. Checking getCancelAt() != null catches Stripe Customer Portal cancellations, where Stripe
        //    populates the cancel_at timestamp but leaves cancel_at_period_end set to false.
        Boolean cancelAtPeriodEnd = Boolean.TRUE.equals(subscription.getCancelAtPeriodEnd())
                || subscription.getCancelAt() != null;

        subscriptionService.updateSubscription(
                subscriptionId,
                status,
                periodStart,
                periodEnd,
                cancelAtPeriodEnd,
                planId
        );

    }

    /**
     * Handles customer.subscription.deleted event.
     * Guaranteed non-null Subscription object by caller.
     */
    private void handleCustomerSubscriptionDeleted(Subscription subscription) {
        // Null guard protects against mock CLI payloads or deserialization edge cases
        // to prevent downstream NullPointerExceptions and invalid database queries.
        String subscriptionId = subscription.getId();
        if (subscriptionId == null) {
            log.error("Received customer.subscription.deleted with missing subscription ID.");
            return;
        }


        subscriptionService.cancelSubscription(subscriptionId);
    }

    /**
     * Handles invoice.paid events for recurring subscription renewals.
     * Guaranteed non-null Invoice object by caller.
     */
    private void handleInvoicePaid(Invoice invoice) {
        // 1. Direct local payload extraction (no blocking API call needed)
        String subscriptionId = extractSubscriptionId(invoice);
        if (subscriptionId == null) {
            log.debug("Invoice {} is not associated with a subscription. Skipping.", invoice.getId());
            return;
        }

        // 3. Extract the active service billing period from line items (recommended in Dahlia)
        InvoiceLineItemCollection lines = invoice.getLines();
        if (lines == null || lines.getData().isEmpty()) {
            log.warn("No line items found for invoice {}", invoice.getId());
            return;
        }

        InvoiceLineItem item = lines.getData().getFirst();
        InvoiceLineItem.Period period = item.getPeriod();

        if (period == null || period.getStart() == null || period.getEnd() == null) {
            log.warn("Missing line item billing period for invoice {}", invoice.getId());
            return;
        }

        Instant periodStart = Instant.ofEpochSecond(period.getStart());
        Instant periodEnd = Instant.ofEpochSecond(period.getEnd());

        // 4. Atomically extend subscription service access in the domain layer
        subscriptionService.renewSubscriptionPeriod(
                subscriptionId,
                periodStart,
                periodEnd
        );
    }

    /**
     * Handles invoice.payment_failed events.
     * Updates active subscriptions to PAST_DUE while leaving INCOMPLETE checkouts intact.
     */
    private void handleInvoicePaymentFailed(Invoice invoice) {
        // 1. Direct local payload extraction
        String subscriptionId = extractSubscriptionId(invoice);
        if (subscriptionId == null) {
            log.debug("Invoice {} is not associated with a subscription. Skipping.", invoice.getId());
            return;
        }

/*        // 2. Race condition guard: trigger HTTP 500 retry if checkout record hasn't landed in DB yet
        if (!subscriptionService.subscriptionExists(subscriptionId)) {
            log.warn("Subscription {} not found in DB for invoice.payment_failed. Retrying via webhook backoff.", subscriptionId);
            throw new IllegalStateException("Subscription " + subscriptionId + " not initialized yet.");
        }*/

        // 3. Delegate status update logic to domain layer
        subscriptionService.markSubscriptionPaymentFailed(subscriptionId);
    }

    /**
     * UTILITY METHODS
     */
    private User getUser(Long userId) {
        return userRepository.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User", userId.toString()));
    }

    /**
     * Guard method to verify if a user can initiate a new Stripe Checkout Session.
     * Only blocks users who currently hold an ACTIVE or PAST_DUE subscription.
     */
    public void validateCanInitiateCheckout(User user) {
        boolean hasActiveOrPastDueSubscription = subscriptionRepository
                .existsByUserIdAndStatusIn(
                        user.getId(),
                        List.of(SubscriptionStatus.ACTIVE, SubscriptionStatus.PAST_DUE)
                );

        if (hasActiveOrPastDueSubscription) {
            throw new BadRequestException(
                    "You already have an active subscription. Please manage your plan or upgrade via the Customer Portal."
            );
        }
    }

    private SubscriptionStatus mapStripeStatusToEnum(String status) {
        return switch (status) {
            case "active" -> SubscriptionStatus.ACTIVE;
            case "trialing" -> SubscriptionStatus.TRIAL;
            case "past_due", "unpaid", "paused", "incomplete_expired" -> SubscriptionStatus.PAST_DUE;
            case "canceled" -> SubscriptionStatus.CANCELLED;
            case "incomplete" -> SubscriptionStatus.INCOMPLETE;
            default -> {
                log.warn("Unmapped Stripe status: {}", status);
                yield null;
            }
        };
    }

    /**
     * Safely extracts metadata from dynamic Stripe objects.
     */
    private Map<String, String> extractMetadata(StripeObject stripeObject) {
        if (stripeObject instanceof Session session) {
            return session.getMetadata() != null ? session.getMetadata() : Collections.emptyMap();
        } else if (stripeObject instanceof Subscription subscription) {
            return subscription.getMetadata() != null ? subscription.getMetadata() : Collections.emptyMap();
        }
        return Collections.emptyMap();
    }

    private Instant toInstant(Long epoch) {
        return epoch != null ? Instant.ofEpochSecond(epoch) : null;
    }

    private Long resolvePlanId(Price price) {
        if (price == null || price.getId() == null) return null;
        return planRepository.findByStripePriceId(price.getId())
                .map(Plan::getId)
                .orElse(null);
    }

    private String extractSubscriptionId(Invoice invoice) {
        // In Dahlia SDK version, use the parent object structure
        var parent = invoice.getParent();
        if (parent == null) return null;

        var subDetails = parent.getSubscriptionDetails();
        if (subDetails == null) return null;

        return subDetails.getSubscription();
    }
}


