package com.Shubh.Projects.Prompt2App.enums;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;

import java.util.Set;

import static com.Shubh.Projects.Prompt2App.enums.ProjectPermission.*;

/**
 * Defines the roles available within a project and the permissions each role grants.
 * <p>
 * Each enum constant invokes the constructor below with its declared permissions.
 * The varargs (...) parameter allows a role to define any number of permissions,
 * which are stored as an immutable Set.
 * <p>
 * Example:
 * EDITOR(VIEW, EDIT)
 * OWNER(VIEW, EDIT, DELETE, VIEW_MEMBERS, MANAGE_MEMBERS)
 */
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Getter
public enum ProjectRole {

    // Editors can modify project content. DELETE is currently included
    // for simplicity but may be restricted to OWNER as the permission
    // model evolves.
    EDITOR(VIEW, EDIT, DELETE, VIEW_MEMBERS),

    // Read-only access.
    VIEWER(VIEW, VIEW_MEMBERS),

    // Full administrative access.
    OWNER(VIEW, EDIT, DELETE, VIEW_MEMBERS, MANAGE_MEMBERS);

    /**
     * Invoked once for each enum constant during class initialization.
     * The supplied permissions are stored as an immutable Set.
     */
    ProjectRole(ProjectPermission... permissions) {
        permissionSet = Set.of(permissions);
    }

    /**
     * Immutable permissions granted by this role.
     */
    Set<ProjectPermission> permissionSet;
}
