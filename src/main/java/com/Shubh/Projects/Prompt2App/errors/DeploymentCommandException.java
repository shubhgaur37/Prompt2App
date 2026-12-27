package com.Shubh.Projects.Prompt2App.errors;

import com.Shubh.Projects.Prompt2App.dto.deploy.CommandResult;
import lombok.Getter;

@Getter
public class DeploymentCommandException extends RuntimeException {
    private final String stage;
    private final CommandResult result;

    // The repair service can use the captured diagnostics instead of parsing application logs.
    public DeploymentCommandException(String stage, CommandResult result) {
        super("Deployment command failed during " + stage + " (exit code " + result.exitCode() + ")");
        this.stage = stage;
        this.result = result;
    }
}
