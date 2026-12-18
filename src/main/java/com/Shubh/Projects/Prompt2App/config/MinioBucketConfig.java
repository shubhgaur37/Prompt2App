package com.Shubh.Projects.Prompt2App.config;

public final class MinioBucketConfig {

    // Bucket names are shared across environments. StorageConfig handles connection settings.
    public static final String PROJECTS = "projects";
    public static final String TEMPLATES = "project-starters";

    // The trailing slash keeps v1 separate from prefixes like v10.
    public static final String REACT_TEMPLATE = "prompt2app-react-starter-v1/";

    private MinioBucketConfig() {
    }
}
