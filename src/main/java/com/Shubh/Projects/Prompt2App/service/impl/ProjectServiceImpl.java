package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.project.ProjectRequest;
import com.Shubh.Projects.Prompt2App.dto.project.ProjectResponse;
import com.Shubh.Projects.Prompt2App.dto.project.ProjectSummaryResponse;
import com.Shubh.Projects.Prompt2App.entity.Project;
import com.Shubh.Projects.Prompt2App.entity.User;
import com.Shubh.Projects.Prompt2App.mapper.ProjectMapper;
import com.Shubh.Projects.Prompt2App.repository.ProjectRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.service.ProjectService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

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

    ProjectRepository projectRepository;
    UserRepository userRepository;
    ProjectMapper projectMapper;

    @Override
    @Transactional
    public ProjectResponse createProject(ProjectRequest request, Long userId) {

        User owner = userRepository.findById(userId).orElseThrow();

        Project project = Project.builder().name(request.name()).owner(owner).build();
        // takes care of nested mappings also
        return projectMapper.toProjectResponse(projectRepository.save(project));
    }

    @Override
    public List<ProjectSummaryResponse> getUserProjects(Long userId) {
//        return projectRepository.findAllAccessibleByUser(userId).stream()
//                .map(projectMapper::toProjectSummaryResponse).toList();

        // better way
        List<Project> userProjects = projectRepository.findAllAccessibleByUser(userId);
        return projectMapper.toListOfProjectSummaryResponse(userProjects);
    }

    @Override
    public ProjectResponse getUserProjectByID(Long id, Long userId) {
        Project project = getAccessibleProjectById(id, userId);
        return projectMapper.toProjectResponse(project);
    }

    @Override
    @Transactional
    public ProjectResponse updateProject(Long id, ProjectRequest request, Long userId) {
        Project project = getAccessibleProjectById(id, userId);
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
    @Transactional
    public void softDeleteProject(Long id, Long userId) {
        Project project = getAccessibleProjectById(id, userId);
        project.setDeletedAt(Instant.now());
    }

    private Project getAccessibleProjectById(Long id, Long userId) {
        return projectRepository.findAccessibleProjectById(id, userId).orElseThrow();
    }
}
