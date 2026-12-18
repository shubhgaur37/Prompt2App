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

    // Soft deletion leaves the row in place, so findById alone would still return it.
    Optional<Project> findByIdAndDeletedAtIsNull(Long id);

    /**
     * Note:
     * This query is defined in ProjectRepository, but the JPQL subquery references
     * ProjectMember to verify access permissions. JPQL can query any mapped entity
     * regardless of the repository it is declared in. While custom queries can
     * technically return other entities, DTOs, or scalar values, the recommended
     * practice is to keep a repository centered around its primary entity (Project)
     * and reference other entities only when they help filter or enrich the result.
     */
    @Query("""
             SELECT p FROM Project p
             WHERE p.deletedAt IS NULL
             AND EXISTS (
                 SELECT 1 FROM ProjectMember pm
                 WHERE p.id = pm.id.projectId 
                 AND pm.id.userId = :userId
             )
             ORDER BY p.updatedAt DESC
            """)
    List<Project> findAllProjectsAccessibleByUser(@Param("userId") Long userId);

    /**
     * Retrieves a specific project only if the requesting user is a member.
     * <p>
     * Query Breakdown:
     * 1. Locate the project by its primary key.
     * 2. Exclude soft-deleted projects.
     * 3. Verify that a matching ProjectMember record exists for the
     * authenticated user, ensuring they are authorized to access it.
     * <p>
     * Why EXISTS?
     * We only need to know whether a membership record exists—we do not need
     * to load the ProjectMember entity itself. EXISTS allows the database to
     * stop searching as soon as the first matching row is found.
     * <p>
     * Note:
     * Even though this method belongs to ProjectRepository, JPQL can freely
     * query other mapped entities. Here we query ProjectMember inside the
     * subquery to enforce authorization while still returning a Project.
     */
    @Query("""
             SELECT p FROM Project p
             WHERE p.id = :projectId
             AND p.deletedAt IS NULL
             AND EXISTS (
                 SELECT 1 FROM ProjectMember pm 
                 WHERE pm.id.projectId = p.id 
                 AND pm.id.userId = :userId
             )
            """)
    Optional<Project> findAccessibleProjectById(
            @Param("projectId") Long projectId,
            @Param("userId") Long userId
    );
}