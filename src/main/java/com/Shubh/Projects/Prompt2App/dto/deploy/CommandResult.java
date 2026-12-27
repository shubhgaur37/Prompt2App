package com.Shubh.Projects.Prompt2App.dto.deploy;

public record CommandResult(int exitCode, String stdout, String stderr) {
    public boolean successful() {
        return exitCode == 0;
    }
}
