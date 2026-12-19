package com.Shubh.Projects.Prompt2App.dto.project.file;


public record FileNodeResponse(String path) {

    @Override
    public String toString() {
        return this.path;
    }
}
