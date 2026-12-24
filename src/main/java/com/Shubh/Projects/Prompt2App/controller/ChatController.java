package com.Shubh.Projects.Prompt2App.controller;

import com.Shubh.Projects.Prompt2App.dto.chat.ChatRequest;
import com.Shubh.Projects.Prompt2App.service.AIGenerationService;
import com.Shubh.Projects.Prompt2App.service.ChatService;
import jakarta.validation.Valid;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import com.Shubh.Projects.Prompt2App.dto.chat.ChatResponse;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.List;

@RestController
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class ChatController {
    AIGenerationService aiGenerationService;
    ChatService chatService;

    @PostMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> streamChat(@RequestBody @Valid ChatRequest chatRequest) {
        return aiGenerationService.streamResponse(chatRequest.message(), chatRequest.projectId())
                .map(data -> ServerSentEvent.<String>builder().data(data).build());
    }

    @GetMapping("/api/projects/{projectId}/chat")
    public ResponseEntity<List<ChatResponse>> getChatHistory(
            @PathVariable Long projectId) {

        return ResponseEntity.ok(
                chatService.getProjectChatHistory(projectId)
        );
    }

}
