package com.Shubh.Projects.Prompt2App.dto.subscription;

public record PlanResponse(
        Long id,
        String name,
        Integer maxProjects,
        Integer maxPreviews
) {
}
