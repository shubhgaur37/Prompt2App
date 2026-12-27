package com.Shubh.Projects.Prompt2App.enums;

public enum ChatEventType {
    THOUGHT,      // "Thought for 2s"
    MESSAGE,      // Standard conversational text
    FILE_EDIT,    // Code generation <file>
    TOOL_LOG,     // "Reading file..." <tool>
    // The execution and repair services create these events from actual results.
    BUILD_ERROR,  // Dependency installation, TypeScript or build failure
    REPAIR        // Automatic repair attempt for a detected error
}
