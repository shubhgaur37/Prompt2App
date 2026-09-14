package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.Subscription;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

    /**
     * Resolves active/trialing subscriptions for a specific user.
     *
     * WHY THIS WORKS (Spring Data JPA Property Traversal):
     * 1. "User"     -> Spring Data inspects Subscription.class and finds the "@ManyToOne User user" field.
     * 2. "Id"       -> Spring Data traverses inside User.class to target its primary key field ("Long id").
     *                  This allows passing a plain Long userId instead of instantiating a full User object.
     * 3. "StatusIn" -> Targets the "SubscriptionStatus status" enum field and generates an SQL IN clause.
     *
     * Generated JPQL equivalent:
     * SELECT s FROM Subscription s WHERE s.user.id = :userId AND s.status IN :statusSet ORDER BY s.status ASC
     */
    List<Subscription> findByUserIdAndStatusInOrderByStatusAsc(Long userId, Set<SubscriptionStatus> statusSet);


    boolean existsByGatewaySubscriptionId(String subscriptionId);

    Optional<Subscription> findByGatewaySubscriptionId(String gatewaySubscriptionId);
}