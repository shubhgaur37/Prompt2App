package com.Shubh.Projects.Prompt2App.dto.project.member;

import com.Shubh.Projects.Prompt2App.enums.ProjectRole;

public record InviteMemberRequest(String email, ProjectRole role) {
}
