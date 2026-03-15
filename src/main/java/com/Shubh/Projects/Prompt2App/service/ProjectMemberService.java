package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.project.member.InviteMemberRequest;
import com.Shubh.Projects.Prompt2App.dto.project.member.ProjectMemberResponse;
import com.Shubh.Projects.Prompt2App.dto.project.member.updateMemberRoleRequest;

import java.util.List;

public interface ProjectMemberService {
    List<ProjectMemberResponse> getProjectMembers(Long projectId, Long userId);

    ProjectMemberResponse inviteMember(Long projectId, InviteMemberRequest request);

    ProjectMemberResponse updateMemberRole(Long projectId, Long memberId, updateMemberRoleRequest request, Long userId);

    void deleteProjectMember(Long projectId, Long memberId, Long userId);
}
