package com.Shubh.Projects.Prompt2App.mapper;

import com.Shubh.Projects.Prompt2App.dto.project.member.ProjectMemberResponse;
import com.Shubh.Projects.Prompt2App.entity.ProjectMember;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface ProjectMemberMapper {

    // Pulls the unique user ID and profile data out of the nested  entity objects.
    // Fields with identical names like 'role' and 'invitedAt' map automatically.
    @Mapping(source = "id.userId", target = "id")
    @Mapping(source = "user.name", target = "name")
    @Mapping(source = "user.email", target = "email")
    @Mapping(source = "user.avatarUrl", target = "avatarUrl")
    ProjectMemberResponse toProjectMemberResponse(ProjectMember member);
}