package com.Shubh.Projects.Prompt2App.entities;

import com.Shubh.Projects.Prompt2App.enums.PreviewStatus;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldDefaults;

import java.time.Instant;

@FieldDefaults(level = AccessLevel.PRIVATE)
@Getter
@Setter
public class ProjectPreview {
    Long id;

    Project project;

    String namespace;
    String podName;
    String previewUrl;

    PreviewStatus status;

    Instant createdAt;
    Instant startedAt;
    Instant terminatedAt;

}
