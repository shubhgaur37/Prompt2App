package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.project.member.InviteMemberRequest;
import com.Shubh.Projects.Prompt2App.dto.project.member.ProjectMemberResponse;
import com.Shubh.Projects.Prompt2App.dto.project.member.updateMemberRoleRequest;
import com.Shubh.Projects.Prompt2App.entity.Project;
import com.Shubh.Projects.Prompt2App.entity.ProjectMember;
import com.Shubh.Projects.Prompt2App.mapper.ProjectMemberMapper;
import com.Shubh.Projects.Prompt2App.repository.ProjectMemberRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectRepository;
import com.Shubh.Projects.Prompt2App.service.ProjectMemberService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProjectMemberServiceImpl implements ProjectMemberService {

    ProjectMemberRepository projectMemberRepository;
    ProjectRepository projectRepository;
    ProjectMemberMapper projectMemberMapper;

    @Override
    public List<ProjectMemberResponse> getProjectMembers(Long projectId, Long userId) {
        // allows only owner to see project members
        getAccessibleProjectById(projectId, userId);

        List<ProjectMemberResponse> projectMemberResponseList = new ArrayList<>();

        // get all members of project including owner
        List<ProjectMember> projectMembers = projectMemberRepository.findAllMembersByProjectId(projectId);

        projectMemberResponseList.addAll(projectMembers
                .stream()
                .map(projectMemberMapper::toProjectMemberResponse)
                .toList()
        );
        return projectMemberResponseList;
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

    private Project getAccessibleProjectById(Long id, Long userId) {
        return projectRepository.findAccessibleProjectById(id, userId).orElseThrow();
    }
}
