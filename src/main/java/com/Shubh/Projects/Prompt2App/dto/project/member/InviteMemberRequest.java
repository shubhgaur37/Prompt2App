package com.Shubh.Projects.Prompt2App.dto.project.member;

import com.Shubh.Projects.Prompt2App.enums.ProjectRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record InviteMemberRequest(@Email @NotBlank String email,
                                  @NotNull ProjectRole role) {
}

