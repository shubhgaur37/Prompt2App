package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.subscription.PlanResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.SubscriptionResponse;
import com.Shubh.Projects.Prompt2App.entity.Plan;
import com.Shubh.Projects.Prompt2App.entity.Subscription;
import com.Shubh.Projects.Prompt2App.entity.User;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.mapper.SubscriptionMapper;
import com.Shubh.Projects.Prompt2App.repository.PlanRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectMemberRepository;
import com.Shubh.Projects.Prompt2App.repository.SubscriptionRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.SubscriptionService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;

@Service
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@Slf4j
public class SubscriptionServiceImpl implements SubscriptionService {
    AuthUtil authUtil;
    SubscriptionRepository subscriptionRepository;
    UserRepository userRepository;
    PlanRepository planRepository;
    SubscriptionMapper subscriptionMapper;
    ProjectMemberRepository projectMemberRepository;
    Integer FREE_TIER_PROJECTS_ALLOWED = 1;

    @Override
    public SubscriptionResponse getActiveSubscription() {
        Long userId = authUtil.getCurrentUserId();

        // Fetches strictly the operational subscription for UI rendering
        Subscription subscription = subscriptionRepository
                .findFirstByUserIdAndStatusIn(
                        userId,
                        Set.of(
                                SubscriptionStatus.ACTIVE,
                                SubscriptionStatus.TRIAL,
                                SubscriptionStatus.PAST_DUE
                        )
                )
                // Uses orElseGet to lazily instantiate a new Subscription entity only when needed,
                // allowing MapStruct to safely map an empty entity into a non-null DTO (with null fields)
                // for clean, predictable frontend state rendering.
                .orElseGet(Subscription::new);

        return subscriptionMapper.toSubscriptionResponse(subscription);
    }

    /**
     * Activates a new subscription in the INCOMPLETE state upon receiving a checkout completion event.
     * <p>
     * EXCEPTION BUBBLING & TRANSACTIONAL ROLLBACK BEHAVIOR:
     * 1. Low-Level Conversion: Underlying JDBC driver network failures (SocketException) or SQL
     * errors are caught by Spring's persistence layer and translated into unchecked Spring
     * DataAccessExceptions (subclasses of RuntimeException).
     * 2. Automatic Rollback: Spring's @Transactional aspect listens specifically for unchecked
     * exceptions (RuntimeException / Error). If any step fails (e.g., getUser/getPlan throws
     * EntityNotFoundException, or database connection drops), Spring automatically rolls back
     * the transaction, ensuring zero partial DB writes.
     * 3. Transparent Bubbling: Because RuntimeExceptions are unchecked, Java's call stack automatically
     * bubbles the exception up through helper methods to the Webhook Controller without requiring
     * explicit 'throws' clauses in the service interface or signature.
     * 4. Stripe Retry Trigger: The top-level Webhook Controller catches this bubbled exception and
     * returns an HTTP 500 response, instructing Stripe to re-queue the event for exponential backoff retries.
     */
    @Override
    @Transactional
    public void activateSubscription(Long userId, Long planId, String subscriptionId) {
        if (subscriptionExists(subscriptionId)) {
            return;
        }

        User user = getUser(userId);
        Plan plan = getPlan(planId);

        // Otherwise create a new subscription
        Subscription subscription = new Subscription();
        subscription.setUser(user);
        subscription.setPlan(plan);
        subscription.setStatus(SubscriptionStatus.INCOMPLETE);
        subscription.setGatewaySubscriptionId(subscriptionId);

        subscriptionRepository.save(subscription);
    }

    /**
     * Synchronizes local subscription state with Stripe lifecycle updates (customer.subscription.updated).
     * Updates fields idempotently to avoid unnecessary database writes.
     * <p>
     * STRIPE PORTAL PLAN CHANGE & PAYMENT FAILURE BEHAVIOR:
     * --------------------------------------------------------------------------------------------------
     * 1. Immediate State Mutation: When a customer changes plans in the Portal, Stripe immediately
     * updates the subscription object's plan/price and generates a prorated invoice.
     * <p>
     * 2. Payment Failure Handling: If the prorated charge fails (e.g. card decline, 3DS issue), Stripe
     * automatically changes the subscription's status to PAST_DUE (or UNPAID based on dashboard settings)
     * and emits `customer.subscription.updated`.
     * <p>
     * 3. Atomic Local Synchronization: This method receives BOTH the new plan ID AND the PAST_DUE status
     * in the same webhook payload. The DB is updated atomically to reflect the new plan alongside PAST_DUE.
     * <p>
     * 4. Access Safeguard: Because status becomes PAST_DUE, feature gating logic requiring ACTIVE status
     * will block the user from accessing upgraded plan features until Stripe Smart Retries succeed
     * and emit `invoice.paid`. If retries exhaust, `customer.subscription.deleted` revokes access.
     */
    @Override
    @Transactional
    public void updateSubscription(String gatewaySubscriptionId, SubscriptionStatus status,
                                   Instant periodStart, Instant periodEnd,
                                   Boolean cancelAtPeriodEnd, Long planId) {

        // 1. Fetch existing subscription domain entity (throws ResourceNotFoundException if missing)
        Subscription subscription = getSubscription(gatewaySubscriptionId);
        boolean hasSubscriptionUpdated = false;

        // 2. Conditionally update status enum (e.g. ACTIVE -> PAST_DUE on payment failure)
        if (status != null && status != subscription.getStatus()) {
            subscription.setStatus(status);
            hasSubscriptionUpdated = true;
        }

        // 3. Update coverage period bounds only if timestamps differ
        if (periodStart != null && !periodStart.equals(subscription.getCurrentPeriodStart())) {
            subscription.setCurrentPeriodStart(periodStart);
            hasSubscriptionUpdated = true;
        }

        if (periodEnd != null && !periodEnd.equals(subscription.getCurrentPeriodEnd())) {
            subscription.setCurrentPeriodEnd(periodEnd);
            hasSubscriptionUpdated = true;
        }

        // 4. Update cancellation flag
        if (cancelAtPeriodEnd != null && !cancelAtPeriodEnd.equals(subscription.getCancelAtPeriodEnd())) {
            subscription.setCancelAtPeriodEnd(cancelAtPeriodEnd);
            hasSubscriptionUpdated = true;
        }

        // 5. Re-link subscription plan (updates to new tier even if status shifts to PAST_DUE)
        if (planId != null && !planId.equals(subscription.getPlan().getId())) {
            Plan newPlan = getPlan(planId);
            subscription.setPlan(newPlan);
            hasSubscriptionUpdated = true;
        }

        // 6. Persist entity only when true state changes occur
        if (hasSubscriptionUpdated) {
            log.debug("Subscription updated for gateway ID {}: status={}, planId={}",
                    gatewaySubscriptionId, status, planId);
            subscriptionRepository.save(subscription);
        }
    }

    @Override
    @Transactional
    public void renewSubscriptionPeriod(String subscriptionId, Instant periodStart, Instant periodEnd) {
        Subscription subscription = getSubscription(subscriptionId);
        // if invoice_paid event did not contain periodStart, then use current period end as the new start
        Instant newStart = periodStart != null ? periodStart : subscription.getCurrentPeriodEnd();

        subscription.setCurrentPeriodStart(newStart);
        subscription.setCurrentPeriodEnd(periodEnd);

        if (subscription.getStatus() == SubscriptionStatus.PAST_DUE || subscription.getStatus() == SubscriptionStatus.INCOMPLETE) {
            subscription.setStatus(SubscriptionStatus.ACTIVE);
        }

        subscriptionRepository.save(subscription);
    }

    /**
     * Handles invoice payment failures (invoice.payment_failed).
     * Updates status to PAST_DUE only for existing active subscribers,
     * allowing Stripe Smart Retries to run while maintaining grace period access.
     */
    @Override
    @Transactional
    public void markSubscriptionPaymentFailed(String gatewaySubscriptionId) {
        Subscription subscription = getSubscription(gatewaySubscriptionId);

        /*
         * STATUS & USE-CASE BREAKDOWN FOR PAYMENT FAILURES:
         *
         * 1. ACTIVE:
         *    - Use Case: Existing paying customer whose card declined during recurring renewal.
         *    - Action: Transition to PAST_DUE to grant a grace period while Stripe Smart Retries run.
         *
         * 2. INCOMPLETE / INCOMPLETE_EXPIRED:
         *    - Use Case: Initial checkout payment fails (e.g., 3DS authentication failure or declined card on signup).
         *    - Action: Skip update. Keeps status as INCOMPLETE so the user is never granted temporary access.
         *
         * 3. TRIALING:
         *    - Use Case: Free trial ends and the first real card payment fails.
         *    - Action: Skip update (or handle explicitly). Keeps status as TRIALING/INCOMPLETE to immediately
         *      revoke access since they have not paid yet.
         *
         * 4. CANCELLED:
         *    - Use Case: Terminal state where the subscription was previously closed.
         *    - Action: Skip update. If the user resubscribes later, Stripe generates a brand-new subscription ID,
         *      which triggers a fresh record via checkout.session.completed.
         *
         * 5. UNCOLLECTIBLE:
         *    - Use Case: Stripe exhausted all Smart Retries without success, or invoice was manually forgiven.
         *    - Action: Skip update. Access revocation is driven downstream by customer.subscription.deleted.
         */
        if (subscription.getStatus() != SubscriptionStatus.ACTIVE) {
            log.debug("Skipping PAST_DUE transition for subscription {} in status {}",
                    gatewaySubscriptionId, subscription.getStatus());
            return;
        }

        subscription.setStatus(SubscriptionStatus.PAST_DUE);
        subscriptionRepository.save(subscription);
    }

    /**
     * Processes final access revocation for a canceled subscription.
     * Triggered by the customer.subscription.deleted webhook event.
     */
    @Override
    @Transactional
    public void cancelSubscription(String gatewaySubscriptionId) {
        // The event fires from stripe only after the billing cycle has ended
        // so the access is not immediately revoked

        // 1. Fetch existing subscription record by Stripe ID
        Subscription subscription = getSubscription(gatewaySubscriptionId);

        // 2. Mark local status as CANCELLED to revoke downstream system access
        subscription.setStatus(SubscriptionStatus.CANCELLED);

        // 3. Persist terminal subscription state (optional with JPA dirty checking, but explicit)
        subscriptionRepository.save(subscription);
    }


    @Override
    public boolean canCreateNewProject() {
        Long userId = authUtil.getCurrentUserId();
        SubscriptionResponse subscriptionResponse = getActiveSubscription();
        PlanResponse planResponse = subscriptionResponse.plan();
        long projectsOwned = projectMemberRepository.countProjectsOwnedByUser(userId);
        if (planResponse == null) {
            // User does not have a subscription, so User is on Free Tier,
            // And we allow atleast a single project on Free Tier
            return projectsOwned < FREE_TIER_PROJECTS_ALLOWED;
        }

        return projectsOwned < planResponse.maxProjects();
    }


    /**
     * Utility methods
     */

    @Override
    public boolean subscriptionExists(String gatewaySubscriptionId) {
        return subscriptionRepository.existsByGatewaySubscriptionId(gatewaySubscriptionId);
    }

    private User getUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId.toString()));
    }

    private Plan getPlan(Long planId) {
        return planRepository.findById(planId)
                .orElseThrow(() -> new ResourceNotFoundException("Plan", planId.toString()));

    }

    private Subscription getSubscription(String gatewaySubscriptionId) {
        return subscriptionRepository.findByGatewaySubscriptionId(gatewaySubscriptionId).orElseThrow(() ->
                new ResourceNotFoundException("Subscription", gatewaySubscriptionId));
    }
}
