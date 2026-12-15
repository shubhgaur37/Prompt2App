package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.ProjectFile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProjectFileRepository extends JpaRepository<ProjectFile, Long> {
    Optional<ProjectFile> findByProjectIdAndPath(Long projectId, String path);

    // Spring Data filters by project.id and leaves the project association lazy.
    // @EntityGraph(attributePaths = "project") would also load the project for the same files.
    List<ProjectFile> findAllByProjectId(Long projectId);
}
