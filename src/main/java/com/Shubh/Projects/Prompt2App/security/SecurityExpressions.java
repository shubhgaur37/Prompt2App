package com.Shubh.Projects.Prompt2App.security;


import com.Shubh.Projects.Prompt2App.enums.ProjectPermission;
import com.Shubh.Projects.Prompt2App.repository.ProjectMemberRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.stereotype.Component;

import static com.Shubh.Projects.Prompt2App.enums.ProjectPermission.*;


/**
 * Custom security expressions for project-level authorization.
 * <p>
 * Each method performs two checks:
 * 1. Verifies that the authenticated user is a member of the project.
 * 2. Verifies that the user's ProjectRole grants the required permission
 * (e.g. VIEW, EDIT, DELETE, MANAGE_MEMBERS).
 * <p>
 * These expressions are intended to be used with @PreAuthorize to prevent
 * unauthorized requests from reaching the controller/service layer.
 */

@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Component("security") // explicitly defined bean name
public class SecurityExpressions {
    ProjectMemberRepository projectMemberRepository;
    AuthUtil authUtil;

    public boolean canViewProject(Long projectId) {
        return hasProjectPermission(projectId, VIEW);
    }

    public boolean canEditProject(Long projectId) {
        return hasProjectPermission(projectId, EDIT);
    }

    // Internal workers receive the user ID captured from an authenticated request.
    public boolean canEditProject(Long projectId, Long userId) {
        return hasProjectPermission(projectId, userId, EDIT);
    }

    public boolean canManageProjectMembers(Long projectId) {
        return hasProjectPermission(projectId, MANAGE_MEMBERS);
    }

    public boolean canDeleteProject(Long projectId) {
        return hasProjectPermission(projectId, DELETE);
    }

    public boolean canViewProjectMembers(Long projectId) {
        return hasProjectPermission(projectId, VIEW_MEMBERS);
    }

    private boolean hasProjectPermission(Long projectId, ProjectPermission permission) {
        return hasProjectPermission(projectId, authUtil.getCurrentUserId(), permission);
    }

    private boolean hasProjectPermission(Long projectId, Long userId, ProjectPermission permission) {
        return projectMemberRepository
                .findRoleByProjectIdUserId(projectId, userId)
                .map(projectRole -> projectRole.getPermissionSet().contains(permission))
                .orElse(false);
    }

}
