package com.Shubh.Projects.Prompt2App.mapper;


import com.Shubh.Projects.Prompt2App.dto.subscription.SubscriptionResponse;
import com.Shubh.Projects.Prompt2App.entity.Subscription;
import org.mapstruct.Mapper;

import java.util.List;

@Mapper(componentModel = "spring")
public interface SubscriptionMapper {

    SubscriptionResponse toSubscriptionResponse(Subscription subscription);
    List<SubscriptionResponse> toListOfSubscriptionResponse(List<Subscription> subscriptionList);
}
