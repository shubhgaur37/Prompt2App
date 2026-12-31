package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.project.ProjectRequest;
import com.Shubh.Projects.Prompt2App.dto.project.ProjectResponse;
import com.Shubh.Projects.Prompt2App.dto.project.ProjectSummaryResponse;
import com.Shubh.Projects.Prompt2App.entity.*;
import com.Shubh.Projects.Prompt2App.enums.ProjectRole;
import com.Shubh.Projects.Prompt2App.errors.BadRequestException;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.mapper.ProjectMapper;
import com.Shubh.Projects.Prompt2App.repository.ProjectFileRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectMemberRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.security.SecurityExpressions;
import com.Shubh.Projects.Prompt2App.service.PreviewLifecycleService;
import com.Shubh.Projects.Prompt2App.service.ProjectService;
import com.Shubh.Projects.Prompt2App.service.SubscriptionService;
import io.minio.CopyObjectArgs;
import io.minio.CopySource;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

import static com.Shubh.Projects.Prompt2App.config.StorageConfig.*;

@Service
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
/*
 * PREFERRED PATTERN: Establishes a read-only baseline transaction at the class level.
 * This keeps a single Persistence Context open across the entire service method execution,
 * eliminating LazyInitializationException errors during DTO mapping while turning off
 * Hibernate dirty-checking for optimal read performance. Write operations explicitly
 * override this with method-level @Transactional annotations.
 */
@Transactional(readOnly = true)
public class ProjectServiceImpl implements ProjectService {

    SubscriptionService subscriptionService;
    ProjectRepository projectRepository;
    ProjectMemberRepository projectMemberRepository;
    ProjectFileRepository projectFileRepository;
    UserRepository userRepository;
    ProjectMapper projectMapper;
    MinioClient minioClient;
    AuthUtil authUtil;
    PreviewLifecycleService previewLifecycleService;
    KubernetesDeploymentService kubernetesDeploymentService;
    SecurityExpressions securityExpressions;
    TransactionTemplate transactionTemplate;

    @Override
    @Transactional
    public ProjectResponse createProject(ProjectRequest request) {
        Long userId = authUtil.getCurrentUserId();
        if (!subscriptionService.canCreateNewProject())
            throw new BadRequestException("Plan Project Limit Reached!! " +
                    "Cannot create a new project with current plan. " +
                    "Try deleting an existing project to create a new one");

//        User owner = userRepository.findById(userId).orElseThrow(
//                () -> new ResourceNotFoundException("User", userId.toString()));

        // Better : Avoids a DB query and fetching the entire user record unnecessarily
        // getReferenceById() returns a lazy proxy without executing a SELECT.
        // We only need the owner's ID to establish the relationship, so loading
        // the complete User entity is unnecessary. Accessing non-ID fields later
        // (e.g. owner.getName()) would initialize the proxy and fetch the entity
        // from the database. This is safe because the authenticated userId comes
        // from a validated JWT. (If a user were deleted after the JWT was issued,
        // the relationship could no longer be created since the referenced User
        // would not exist, typically resulting in a foreign key constraint
        // violation. Handling this scenario is intentionally out of scope.)
        User owner = userRepository.getReferenceById(userId);

        // 1. Build and save the core Project entity
        Project project = Project.builder()
                .name(request.name())
                .build();

        Project savedProject = projectRepository.save(project);

        // 2. Automatically seed the owner into the project_members table
        ProjectMember ownerMembership = ProjectMember.builder()
                .id(new ProjectMemberId(savedProject.getId(), owner.getId()))
                .project(savedProject)
                .user(owner)
                .role(ProjectRole.OWNER) // Set their role explicitly
                .invitedAt(Instant.now()) // use the manually set timestamp instead of db level creation timestamp
                .acceptedAt(Instant.now()) // The owner is auto-accepted
                .build();

        projectMemberRepository.save(ownerMembership);

        copyProjectTemplate(savedProject, owner);

        return projectMapper.toProjectResponse(savedProject);
    }

    private void copyProjectTemplate(Project project, User owner) {
        var objects = minioClient.listObjects(ListObjectsArgs.builder()
                .bucket(TEMPLATES)
                .prefix(REACT_TEMPLATE)
                .recursive(true)
                .build());

        boolean copied = false;
        for (var result : objects) {
            String sourceKey;
            try {
                sourceKey = result.get().objectName();
            } catch (Exception e) {
                throw new IllegalStateException("Failed to read template " + REACT_TEMPLATE, e);
            }

            // Example: prompt2app-react-starter-v1/src/main.tsx -> src/main.tsx -> 101/src/main.tsx
            String path = sourceKey.substring(REACT_TEMPLATE.length());
            String destinationKey = project.getId() + "/" + path;

            // Flush first so DB constraints are checked before copying this file.
            // The insert stays in createProject's transaction and rolls back if copying fails.
            // FileTreeAdvisor reads the project tree from PostgreSQL.
            projectFileRepository.saveAndFlush(ProjectFile.builder()
                    .project(project)
                    .path(path)
                    .fileName(path.substring(path.lastIndexOf('/') + 1))
                    .minIoObjectKey(destinationKey)
                    .createdBy(owner)
                    .updatedBy(owner)
                    .updatedAt(Instant.now())
                    .build());

            try {
                minioClient.copyObject(CopyObjectArgs.builder()
                        .source(CopySource.builder().bucket(TEMPLATES).object(sourceKey).build())
                        .bucket(PROJECTS)
                        .object(destinationKey)
                        .build());
            } catch (Exception e) {
                // A database rollback cannot undo earlier MinIO copies.
                throw new IllegalStateException("Failed to copy template for project " + project.getId(), e);
            }

            copied = true;
        }

        if (!copied) {
            throw new IllegalStateException("Empty or missing project template: " + REACT_TEMPLATE);
        }
    }

    @Override
    public List<ProjectSummaryResponse> getUserProjects() {
        Long userId = authUtil.getCurrentUserId();
        // better way
        List<Project> userProjects = projectRepository.findAllProjectsAccessibleByUser(userId);
        return projectMapper.toListOfProjectSummaryResponse(userProjects);
    }

    @Override
    @PreAuthorize("@security.canViewProject(#projectId)")
    public ProjectResponse getUserProjectByID(Long projectId) {
        Project project = getActiveProjectById(projectId);
        return projectMapper.toProjectResponse(project);
    }

    @Override
    @Transactional
    @PreAuthorize("@security.canEditProject(#projectId)")
    public ProjectResponse updateProject(Long projectId, ProjectRequest request) {
        Project project = getActiveProjectById(projectId);
        project.setName(request.name());
        /*
         * Forces Hibernate to immediately execute the SQL UPDATE statement in the database.
         * This ensures database-level lifecycles (like @UpdateTimestamp) are evaluated
         * right now, so the updated timestamp is available to the Java object.
         * * CRITICAL: This writes to the database buffer but does NOT commit. If a failure
         * occurs after this line, the entire operation is still fully rolled back.
         */
        project = projectRepository.saveAndFlush(project); //
        return projectMapper.toProjectResponse(project);
    }

    @Override
    // Suspend the class-level transaction. The transaction below must commit
    // inside the lock, before we reach finally and release it.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize("@security.canDeleteProject(#projectId)")
    public void softDeleteProject(Long projectId) {
        // Same lock as deployment, dependency refresh and pod cleanup. If any of
        // them owns it, return HTTP 409 so the user can retry after it finishes.
        var lock = kubernetesDeploymentService.acquireLock(projectId);
        try {
            // Start the transaction inside the lock so commit finishes before release.
            transactionTemplate.executeWithoutResult(status -> {
                if (!securityExpressions.canDeleteProject(projectId)) {
                    throw new AccessDeniedException("Project delete permission required");
                }
                Project project = getActiveProjectById(projectId);
                project.setDeletedAt(Instant.now());
                // Flush first to catch database errors before invalidating the route.
                // Redis is independent of the DB transaction. If commit fails after
                // removal, the still-active project can be deployed again.
                projectRepository.flush();
                kubernetesDeploymentService.renewLock(lock);
                // Block new preview requests immediately. The reaper removes the pod later.
                previewLifecycleService.removeRoute(projectId);
            });
        } finally {
            kubernetesDeploymentService.releaseLock(lock);
        }
    }

    // @PreAuthorize already checks membership and permissions. Recheck deletedAt
    // because the project may have been deleted since authorization.
    private Project getActiveProjectById(Long projectId) {
        return projectRepository.findByIdAndDeletedAtIsNull(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project", projectId.toString()));
    }
}
