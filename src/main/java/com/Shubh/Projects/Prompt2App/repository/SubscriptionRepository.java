package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.Subscription;
import com.Shubh.Projects.Prompt2App.enums.SubscriptionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

    boolean existsByGatewaySubscriptionId(String subscriptionId);

    Optional<Subscription> findByGatewaySubscriptionId(String gatewaySubscriptionId);

    boolean existsByUserIdAndStatusIn(Long id, List<SubscriptionStatus> active);

    Optional<Subscription> findFirstByUserIdAndStatusIn(Long userId, Set<SubscriptionStatus> active);
}