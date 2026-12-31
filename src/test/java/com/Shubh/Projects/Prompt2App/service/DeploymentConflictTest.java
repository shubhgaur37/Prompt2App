package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.controller.ProjectController;
import com.Shubh.Projects.Prompt2App.errors.GlobalExceptionHandler;
import com.Shubh.Projects.Prompt2App.errors.ProjectBusyException;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeploymentConflictTest {
    private static final String MESSAGE = "Project is busy with another operation. Please try again shortly.";
    private final DeploymentService deploymentService = mock(DeploymentService.class);

    @Test
    void manualDeploymentReturnsFriendlyConflictMessage() throws Exception {
        when(deploymentService.deploy(3L)).thenThrow(new ProjectBusyException());
        var mvc = MockMvcBuilders.standaloneSetup(new ProjectController(mock(ProjectService.class), deploymentService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(post("/api/projects/3/deploy"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(MESSAGE));
    }

    @Test
    void automaticDeploymentReturnsSameMessageWithoutLlmRepair() {
        when(deploymentService.deployForGeneration(3L, 7L)).thenThrow(new ProjectBusyException());
        var result = new BuildErrorResolverService(deploymentService).build(3L, 7L).block();

        assertFalse(result.successful());
        assertFalse(result.repairable());
        assertEquals(MESSAGE, result.diagnostics());
    }
}
