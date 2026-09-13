package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutRequest;
import com.Shubh.Projects.Prompt2App.dto.subscription.CheckoutResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.PortalResponse;
import com.Shubh.Projects.Prompt2App.entity.Plan;
import com.Shubh.Projects.Prompt2App.entity.User;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.repository.PlanRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.PaymentProcessor;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.param.checkout.SessionCreateParams;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;


@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class StripePaymentProcessor implements PaymentProcessor {
    final AuthUtil authUtil;
    final PlanRepository planRepository;
    final UserRepository userRepository;

    @Value("${client.url}")
    String frontendUrl;

    @Override
    public CheckoutResponse createCheckoutSessionUrl(CheckoutRequest request) {
        Plan plan = planRepository.findById(request.planId())
                .orElseThrow(()-> new ResourceNotFoundException("Plan",request.planId().toString()));

        Long userId = authUtil.getCurrentUserId();
        User user = userRepository.findById(userId).orElseThrow(()-> new ResourceNotFoundException("User",userId.toString()));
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
                .putMetadata("user_id",userId.toString())
                .putMetadata("plan_id",plan.getId().toString());

        try {
            if (user.hasStripeCustomerID()){
                params.setCustomer(user.getStripeCustomerId());
            }
            else{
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
        return null;
    }

    @Override
    public String handlePaymentWebhookEvents(String payload, String signatureHeader) {
        return null;
    }

}
