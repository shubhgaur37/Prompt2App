package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.project.member.InviteMemberRequest;
import com.Shubh.Projects.Prompt2App.dto.project.member.ProjectMemberResponse;
import com.Shubh.Projects.Prompt2App.dto.project.member.updateMemberRoleRequest;
import com.Shubh.Projects.Prompt2App.service.ProjectMemberService;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ProjectMemberServiceImpl implements ProjectMemberService {
    @Override
    public List<ProjectMemberResponse> getProjectMembers(Long projectId, Long userId) {
        return List.of();
    }

    @Override
    public ProjectMemberResponse inviteMember(Long projectId, InviteMemberRequest request) {
        return null;
    }

    @Override
    public ProjectMemberResponse updateMemberRole(Long projectId, Long memberId, updateMemberRoleRequest request, Long userId) {
        return null;
    }

    @Override
    public void deleteProjectMember(Long projectId, Long memberId, Long userId) {

    }
}
