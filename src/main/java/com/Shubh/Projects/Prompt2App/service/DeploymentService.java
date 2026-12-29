package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.deploy.DeployResponse;

public interface DeploymentService {

    DeployResponse deploy(Long projectId);

    // Internal generation worker passes the server-captured authenticated user ID.
    DeployResponse deployForGeneration(Long projectId, Long userId);

    // Called by the authorized generation's save worker after package.json changes.
    void refreshDependenciesIfActive(Long projectId);

}
