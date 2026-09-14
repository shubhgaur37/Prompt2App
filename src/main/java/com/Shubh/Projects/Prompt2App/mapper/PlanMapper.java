package com.Shubh.Projects.Prompt2App.mapper;

import com.Shubh.Projects.Prompt2App.dto.subscription.PlanResponse;
import com.Shubh.Projects.Prompt2App.entity.Plan;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface PlanMapper {

    PlanResponse toPlanResponse(Plan plan);
}
