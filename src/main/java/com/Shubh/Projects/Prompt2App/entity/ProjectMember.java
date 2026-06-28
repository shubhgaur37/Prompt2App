package com.Shubh.Projects.Prompt2App.entity;

import com.Shubh.Projects.Prompt2App.enums.ProjectRole;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "project_members", indexes = {
        @Index(name = "idx_project_members_user_id", columnList = "user_id") // for user project lookups
})
public class ProjectMember {

    @EmbeddedId
    ProjectMemberId id;

    /*
     * RATIONALE FOR @ManyToOne & @MapsId:
     * 1. @ManyToOne: A bridge/join table row represents a single assignment. Many membership
     * rows can point to the same ONE Project, and many rows can point to the same ONE User.
     * Using @OneToOne here would break the model by restricting a Project to only one total
     * member, and a User to only one total project.
     * 2. @MapsId("fieldName"): Instructs Hibernate to mirror the primary key value from the
     * matching field within the @EmbeddedId (ProjectMemberId) directly into this entity
     * relationship column. This prevents Hibernate from creating duplicate, redundant foreign
     * key columns in the table schema.
     * * ARCHITECTURAL BENEFITS OF THIS APPROACH:
     * 1. RICH RELATIONSHIP METADATA: Allows storing transaction-specific audit data directly
     * on the link itself (e.g., 'role', 'invitedAt', 'acceptedAt'), which is impossible
     * using a standard hidden @ManyToMany collection.
     * 2. HIGH PERFORMANCE & SCALABILITY: Enables direct query access, sorting, and pagination
     * on the membership table. This avoids loading massive collection lists (e.g., project.getUsers())
     * entirely into JVM memory, which prevents out-of-memory errors in production.
     */

    @ManyToOne
    @MapsId("projectId")
    Project project;

    @ManyToOne
    @MapsId("userId")
    User user;

    @Enumerated(EnumType.STRING) // Best practice to ensure Enums save as Strings in the DB
    @Column(nullable = false)
    ProjectRole role;

    @CreationTimestamp
    Instant invitedAt;

    Instant acceptedAt;
}