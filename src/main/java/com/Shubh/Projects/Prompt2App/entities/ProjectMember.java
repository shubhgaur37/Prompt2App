package com.Shubh.Projects.Prompt2App.entities;

import com.Shubh.Projects.Prompt2App.enums.ProjectRole;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldDefaults;

import java.time.Instant;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
public class ProjectMember {
    ProjectMemberId id;

    Project project;

    User user;

    ProjectRole role;

    Instant invitedAt;
    Instant acceptedAt;

}
