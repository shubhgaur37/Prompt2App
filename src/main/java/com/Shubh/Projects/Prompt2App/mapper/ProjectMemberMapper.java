package com.Shubh.Projects.Prompt2App.mapper;

import com.Shubh.Projects.Prompt2App.dto.project.member.ProjectMemberResponse;
import com.Shubh.Projects.Prompt2App.entity.ProjectMember;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface ProjectMemberMapper {

    // need to explicitly define mappings from nested objects
    @Mapping(source = "id.userId",target = "id")
    @Mapping(source = "user.name",target = "name")
    @Mapping(source = "user.email",target = "email")
    @Mapping(source = "user.avatarUrl",target = "avatarUrl")
    ProjectMemberResponse toProjectMemberResponse(ProjectMember member);
}
