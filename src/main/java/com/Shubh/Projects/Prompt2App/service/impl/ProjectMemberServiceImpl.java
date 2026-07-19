package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.project.member.InviteMemberRequest;
import com.Shubh.Projects.Prompt2App.dto.project.member.ProjectMemberResponse;
import com.Shubh.Projects.Prompt2App.dto.project.member.UpdateMemberRoleRequest;
import com.Shubh.Projects.Prompt2App.entity.Project;
import com.Shubh.Projects.Prompt2App.entity.ProjectMember;
import com.Shubh.Projects.Prompt2App.entity.ProjectMemberId;
import com.Shubh.Projects.Prompt2App.entity.User;
import com.Shubh.Projects.Prompt2App.errors.BadRequestException;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.mapper.ProjectMemberMapper;
import com.Shubh.Projects.Prompt2App.repository.ProjectMemberRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.service.ProjectMemberService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProjectMemberServiceImpl implements ProjectMemberService {

    ProjectMemberRepository projectMemberRepository;
    ProjectRepository projectRepository;
    UserRepository userRepository;
    ProjectMemberMapper projectMemberMapper;
    AuthUtil authUtil;

    @Override
    @PreAuthorize("@security.canViewProjectMembers(#projectId)")
    public List<ProjectMemberResponse> getProjectMembers(Long projectId) {
        Long userId = authUtil.getCurrentUserId();

        // project existence check [not soft deleted]
        getAccessibleProjectById(projectId, userId);

        // get all members of project including owner
        return projectMemberRepository.findAllMembersByProjectId(projectId)
                .stream()
                .map(projectMemberMapper::toProjectMemberResponse)
                .toList();
    }

    @Override
    @Transactional
    @PreAuthorize("@security.canManageProjectMembers(#projectId)")
    public ProjectMemberResponse inviteMember(Long projectId, InviteMemberRequest request) {

        Long userId = authUtil.getCurrentUserId();

        Project project = getAccessibleProjectById(projectId, userId);

        // 2. Fetch target user
        User userToBeInvited = userRepository.findByUsername(request.username())
                .orElseThrow(() -> new ResourceNotFoundException("Username", request.username()));

        // 3. Block self-invite
        if (userToBeInvited.getId().equals(userId)) {
            throw new BadRequestException("Cannot Invite Self");
        }

        // 4. Block duplicate invitations or existing members
        ProjectMemberId memberId = new ProjectMemberId(projectId, userToBeInvited.getId());
        if (projectMemberRepository.existsById(memberId)) {
            throw new BadRequestException("User is already a member or has a pending invitation to this project");
        }

        // 5. Build and save the new member
        ProjectMember newMember = ProjectMember.builder()
                .id(memberId)
                .project(project)
                .user(userToBeInvited)
                .role(request.role())
                .build();

        return projectMemberMapper.toProjectMemberResponse(projectMemberRepository.saveAndFlush(newMember));
    }

    @Override
    @Transactional
    @PreAuthorize("@security.canManageProjectMembers(#projectId)")
    public ProjectMemberResponse updateMemberRole(Long projectId, Long memberId, UpdateMemberRoleRequest request) {
        Long userId = authUtil.getCurrentUserId();
        // 1. Check if the caller is the owner and has access
        getAccessibleProjectById(projectId, userId);

        // 2. Prevent the owner from modifying their own role via this endpoint
        if (memberId.equals(userId)) {
            throw new BadRequestException("Already at the highest access level [OWNER]");
        }

        // 3. Fetch the target member using the composite key
        ProjectMember member = projectMemberRepository.findById(new ProjectMemberId(projectId, memberId))
                .orElseThrow(() -> new ResourceNotFoundException("Member", memberId.toString()));

        // 4. Update the role
        member.setRole(request.role());

        // 5. Map and return the updated state
        return projectMemberMapper.toProjectMemberResponse(projectMemberRepository.save(member));
    }

    @Transactional
    @Override
    @PreAuthorize("@security.canManageProjectMembers(#projectId)")
    public void removeProjectMember(Long projectId, Long memberId) {
        Long userId = authUtil.getCurrentUserId();
        getAccessibleProjectById(projectId, userId);

        // 2. Prevent the owner from removing themselves from the project
        if (memberId.equals(userId)) {
            throw new BadRequestException("Project Owner Removal Not Allowed");
        }

        ProjectMemberId projectMemberId = new ProjectMemberId(projectId, memberId);

        if (!projectMemberRepository.existsById(projectMemberId))
            throw new ResourceNotFoundException("Project_Member", memberId.toString());

        projectMemberRepository.deleteById(new ProjectMemberId(projectId, memberId));
    }

    private Project getAccessibleProjectById(Long id, Long userId) {
        return projectRepository.findAccessibleProjectById(id, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Project", id.toString()));
    }
}
