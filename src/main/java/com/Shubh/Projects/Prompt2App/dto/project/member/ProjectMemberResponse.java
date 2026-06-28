package com.Shubh.Projects.Prompt2App.dto.project.member;

import com.Shubh.Projects.Prompt2App.enums.ProjectRole;

import java.time.Instant;

public record ProjectMemberResponse(
        Long id,
        String username,
        String name,
        ProjectRole role,
        Instant invitedAt
) {
}
