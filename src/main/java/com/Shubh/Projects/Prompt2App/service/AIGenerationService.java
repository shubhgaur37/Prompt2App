package com.Shubh.Projects.Prompt2App.service;

import jakarta.validation.constraints.NotBlank;
import reactor.core.publisher.Flux;

public interface AIGenerationService {

    Flux<String> streamResponse(@NotBlank String userPrompt, Long projectId);
}
