package com.Shubh.Projects.Prompt2App.mapper;

import com.Shubh.Projects.Prompt2App.dto.project.file.FileNodeResponse;
import com.Shubh.Projects.Prompt2App.entity.ProjectFile;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface ProjectFileMapper {

    FileNodeResponse toFileNodeResponse(ProjectFile projectFile);
}
