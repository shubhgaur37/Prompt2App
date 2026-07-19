package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.project.ProjectRequest;
import com.Shubh.Projects.Prompt2App.dto.project.ProjectResponse;
import com.Shubh.Projects.Prompt2App.dto.project.ProjectSummaryResponse;

import java.util.List;

public interface ProjectService {

    ProjectResponse createProject(ProjectRequest request);

    List<ProjectSummaryResponse> getUserProjects();

    ProjectResponse getUserProjectByID(Long projectId);

    ProjectResponse updateProject(Long projectId, ProjectRequest request);

    void softDeleteProject(Long projectId);
}
