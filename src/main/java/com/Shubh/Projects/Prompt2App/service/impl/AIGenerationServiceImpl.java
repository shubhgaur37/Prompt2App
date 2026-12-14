package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.service.AIGenerationService;
import reactor.core.publisher.Flux;

public class AIGenerationServiceImpl implements AIGenerationService {

    @Override
    public Flux<String> streamResponse(String message, Long aLong) {
        return null;
    }
}
