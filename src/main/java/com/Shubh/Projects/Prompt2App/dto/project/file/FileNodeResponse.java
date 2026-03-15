package com.Shubh.Projects.Prompt2App.dto.project.file;

import java.time.Instant;

public record FileNodeResponse(String path, Instant modifiedAt, Long size, String type) {
}
