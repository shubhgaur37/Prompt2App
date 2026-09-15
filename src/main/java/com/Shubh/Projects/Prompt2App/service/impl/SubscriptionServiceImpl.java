package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.subscription.SubscriptionResponse;
import com.Shubh.Projects.Prompt2App.entity.Plan;
import com.Shubh.Projects.Prompt2App.entity.Subscription;
import com.Shubh.Projects.Prompt2App.entity.User;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.mapper.SubscriptionMapper;
import com.Shubh.Projects.Prompt2App.repository.PlanRepository;
import com.Shubh.Projects.Prompt2App.repository.SubscriptionRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.SubscriptionService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class SubscriptionServiceImpl implements SubscriptionService {
    AuthUtil authUtil;
    SubscriptionRepository subscriptionRepository;
    UserRepository userRepository;
    PlanRepository planRepository;
    SubscriptionMapper subscriptionMapper;

    // todo: test with multiple subscriptions for a single user
    // todo: check the stripe portal for subscription change
    @Override
    public List<SubscriptionResponse> getAllSubscriptions() {
        Long userId = authUtil.getCurrentUserId();

        // shows all subscriptions in this order of status : ACTIVE, TRIAL, PAST_DUE
        List<Subscription> subscriptionList = subscriptionRepository.findByUserIdAndStatusInOrderByStatusAsc(userId, Set.of(
                SubscriptionStatus.ACTIVE,
                SubscriptionStatus.TRIAL,
                SubscriptionStatus.PAST_DUE));

        return subscriptionMapper.toListOfSubscriptionResponse(subscriptionList);
    }

    /**
     * Activates a new subscription in the INCOMPLETE state upon receiving a checkout completion event.
     *
     * EXCEPTION BUBBLING & TRANSACTIONAL ROLLBACK BEHAVIOR:
     * 1. Low-Level Conversion: Underlying JDBC driver network failures (SocketException) or SQL
     *    errors are caught by Spring's persistence layer and translated into unchecked Spring
     *    DataAccessExceptions (subclasses of RuntimeException).
     * 2. Automatic Rollback: Spring's @Transactional aspect listens specifically for unchecked
     *    exceptions (RuntimeException / Error). If any step fails (e.g., getUser/getPlan throws
     *    EntityNotFoundException, or database connection drops), Spring automatically rolls back
     *    the transaction, ensuring zero partial DB writes.
     * 3. Transparent Bubbling: Because RuntimeExceptions are unchecked, Java's call stack automatically
     *    bubbles the exception up through helper methods to the Webhook Controller without requiring
     *    explicit 'throws' clauses in the service interface or signature.
     * 4. Stripe Retry Trigger: The top-level Webhook Controller catches this bubbled exception and
     *    returns an HTTP 500 response, instructing Stripe to re-queue the event for exponential backoff retries.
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

    @Override
    @Transactional
    public void updateSubscription(String subscriptionId, SubscriptionStatus status,
                                   Instant periodStart, Instant periodEnd,
                                   Boolean cancelAtPeriodEnd, Long planId) {

    }

    @Override
    @Transactional
    public void renewSubscriptionPeriod(String subscriptionId, Instant periodStart, Instant periodEnd) {
        Subscription subscription = getSubscription(subscriptionId);
        // if invoice_paid event did not contain periodStart, then use current period end as the new start
        Instant newStart = periodStart != null?periodStart:subscription.getCurrentPeriodEnd();
        //todo: check how is this getting initialized
        subscription.setCurrentPeriodStart(newStart);
        subscription.setCurrentPeriodEnd(periodEnd);

        if(subscription.getStatus() == SubscriptionStatus.PAST_DUE || subscription.getStatus() == SubscriptionStatus.INCOMPLETE) {
            subscription.setStatus(SubscriptionStatus.ACTIVE);
        }

        subscriptionRepository.save(subscription);
    }

    @Override
    public void markSubscriptionPaymentFailed(String subscriptionId) {

    }

    @Override
    public void cancelSubscription(String subscriptionId) {

    }

    @Override
    public boolean subscriptionExists(String subscriptionId) {
        return subscriptionRepository.existsByGatewaySubscriptionId(subscriptionId);
    }

    ///  Utility methods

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
