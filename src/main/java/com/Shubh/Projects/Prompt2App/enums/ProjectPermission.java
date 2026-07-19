package com.Shubh.Projects.Prompt2App.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Fine-grained permissions that can be granted within a project.
 * <p>
 * Each enum constant has a stable permission string value instead of relying on
 * the enum name.
 * <p>
 * Example:
 * ProjectPermission.EDIT.name()     -> "EDIT"
 * ProjectPermission.EDIT.getValue() -> "project:edit"
 * <p>
 * Using a separate permission string allows the Java enum to be renamed
 * without changing the permission exposed to clients or stored in the
 * database. For example, renaming EDIT to MODIFY would change:
 * <p>
 * MODIFY.name()     -> "MODIFY"
 * MODIFY.getValue() -> "project:edit"   // unchanged
 * <p>
 * Existing authorization rules and persisted permissions continue to work.
 */

@RequiredArgsConstructor
@Getter
public enum ProjectPermission {

    VIEW("project:view"),
    EDIT("project:edit"),
    DELETE("project:delete"),
    VIEW_MEMBERS("project:view_members"),
    MANAGE_MEMBERS("project:manage_members");

    private final String value;
}