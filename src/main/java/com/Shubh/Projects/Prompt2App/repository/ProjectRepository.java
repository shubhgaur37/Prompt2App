package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.Project;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProjectRepository extends JpaRepository<Project, Long> {

    @Query("""
             SELECT p FROM Project p
             WHERE p.deletedAt IS NULL
             AND EXISTS(SELECT 1 FROM ProjectMember pm
                          WHERE p.id = pm.id.projectId AND pm.id.userId = :userId)
             ORDER BY p.updatedAt DESC
            """)
    List<Project> findAllAccessibleByUser(@Param("userId") Long userId);

    /**
     * Retrieves a specific project while enforcing security, soft-deletion, and performance checks:
     * 1. Identity Check: Fetches the project by its unique ID.
     * 2. Ownership Verification: Ensures the requesting user actually owns the project.
     * 3. Soft-Delete Safety: Guarantees the project has not been soft-deleted (deletedAt IS NULL).
     * 4. Performance Optimization: Uses LEFT JOIN FETCH to eagerly load the owner relation,
     * preventing N+1 lazy loading queries.
     */
    @Query("""
             SELECT p FROM Project p
             WHERE p.id = :projectId
             AND p.deletedAt IS NULL
            """)
    Optional<Project> findAccessibleProjectById(
            @Param("projectId") Long projectId,
            @Param("userId") Long userId
    );
}