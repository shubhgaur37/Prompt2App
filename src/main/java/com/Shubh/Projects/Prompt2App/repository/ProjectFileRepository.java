package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.ProjectFile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProjectFileRepository extends JpaRepository<ProjectFile, Long> {
    Optional<ProjectFile> findByProjectIdAndPath(Long projectId, String path);
}
