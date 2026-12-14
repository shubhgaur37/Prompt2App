package com.Shubh.Projects.Prompt2App.dto.chat;

import jakarta.validation.constraints.NotBlank;

public record ChatRequest(@NotBlank String message, Long projectId) {
}
