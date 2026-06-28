package com.Shubh.Projects.Prompt2App.dto.project.member;

import com.Shubh.Projects.Prompt2App.enums.ProjectRole;
import jakarta.validation.constraints.NotNull;

public record UpdateMemberRoleRequest(@NotNull ProjectRole role) {
}
