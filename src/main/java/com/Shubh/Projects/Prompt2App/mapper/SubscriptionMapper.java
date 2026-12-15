package com.Shubh.Projects.Prompt2App.mapper;


import com.Shubh.Projects.Prompt2App.dto.subscription.PlanResponse;
import com.Shubh.Projects.Prompt2App.dto.subscription.SubscriptionResponse;
import com.Shubh.Projects.Prompt2App.entity.Plan;
import com.Shubh.Projects.Prompt2App.entity.Subscription;
import org.mapstruct.Mapper;


@Mapper(componentModel = "spring")
public interface SubscriptionMapper {
    SubscriptionResponse toSubscriptionResponse(Subscription subscription);

    PlanResponse toPlanResponse(Plan plan);
}
