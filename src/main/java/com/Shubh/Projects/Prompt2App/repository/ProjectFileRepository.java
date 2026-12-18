package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.ProjectFile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProjectFileRepository extends JpaRepository<ProjectFile, Long> {
    Optional<ProjectFile> findByProjectIdAndPath(Long projectId, String path);

    Optional<ProjectFile> findByProjectIdAndPathAndProjectDeletedAtIsNull(Long projectId, String path);

    // Filtering on project.deletedAt joins Project but leaves the association lazy.
    // @EntityGraph(attributePaths = "project") would also load the project for the same files.
    List<ProjectFile> findAllByProjectIdAndProjectDeletedAtIsNull(Long projectId);
}
