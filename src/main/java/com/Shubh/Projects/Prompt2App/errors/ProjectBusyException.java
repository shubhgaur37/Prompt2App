package com.Shubh.Projects.Prompt2App.errors;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class ProjectBusyException extends ResponseStatusException {
    public ProjectBusyException() {
        super(HttpStatus.CONFLICT, "Project is busy with another operation. Please try again shortly.");
    }
}
