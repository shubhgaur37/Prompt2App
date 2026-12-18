package com.Shubh.Projects.Prompt2App.repository;

import com.Shubh.Projects.Prompt2App.entity.ProjectMember;
import com.Shubh.Projects.Prompt2App.entity.ProjectMemberId;
import com.Shubh.Projects.Prompt2App.enums.ProjectRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProjectMemberRepository extends JpaRepository<ProjectMember, ProjectMemberId> {

    /*
     * PERFORMANCE NOTE & MYTH BUSTING:
     * Using 'LEFT JOIN FETCH' here does NOT join or load entire tables into memory.
     * The database utilizes the index-backed WHERE clause to isolate ONLY the tiny subset
     * of rows matching the target 'projectId'. It then joins the 'users' table exclusively
     * against that tiny filtered list.
     * * This allows Hibernate to fetch both the membership details and the associated user
     * profile data together in 1 single database roundtrip, completely eliminating the N+1
     * query problem while remaining highly efficient on large production tables.
     */
    @Query("""
            SELECT pm FROM ProjectMember pm
            LEFT JOIN FETCH pm.user
            WHERE pm.id.projectId = :projectId
            """)
    List<ProjectMember> findAllMembersByProjectId(@Param("projectId") Long projectId);

    // Soft deletion preserves memberships. The implicit join on pm.project prevents
    // those roles from granting access to a deleted project.
    @Query("""
            SELECT pm.role FROM ProjectMember pm
            WHERE pm.id.projectId = :projectId
            AND pm.id.userId = :userId
            AND pm.project.deletedAt IS NULL
            """)
    Optional<ProjectRole> findRoleByProjectIdUserId(@Param("projectId") Long projectId, @Param("userId") Long userId);

    // Navigating pm.project.deletedAt implicitly joins Project. Deleted projects release quota.
    @Query("""
            SELECT COUNT(pm)
            FROM ProjectMember pm
            WHERE pm.id.userId = :userId
            AND pm.role = 'OWNER'
            AND pm.project.deletedAt IS NULL
            """)
    Long countProjectsOwnedByUser(@Param("userId") Long userId);
}
