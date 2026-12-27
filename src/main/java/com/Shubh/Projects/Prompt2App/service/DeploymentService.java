package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.deploy.DeployResponse;

public interface DeploymentService {

    DeployResponse deploy(Long projectId);

    // Called by the authorized generation's save worker after package.json changes.
    void refreshDependenciesIfActive(Long projectId);

}
