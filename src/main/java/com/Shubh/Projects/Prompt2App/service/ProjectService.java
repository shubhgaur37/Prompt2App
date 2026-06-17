package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.project.ProjectRequest;
import com.Shubh.Projects.Prompt2App.dto.project.ProjectResponse;
import com.Shubh.Projects.Prompt2App.dto.project.ProjectSummaryResponse;

import java.util.List;

public interface ProjectService {

    ProjectResponse createProject(ProjectRequest request, Long userId);

    List<ProjectSummaryResponse> getUserProjects(Long userId);

    ProjectResponse getUserProjectByID(Long projectId, Long userId);

    ProjectResponse updateProject(Long id, ProjectRequest request, Long userId);

    void softDeleteProject(Long id, Long userId);
}
