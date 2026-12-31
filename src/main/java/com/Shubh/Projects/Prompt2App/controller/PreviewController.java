package com.Shubh.Projects.Prompt2App.controller;

import com.Shubh.Projects.Prompt2App.service.PreviewLifecycleService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/projects/{projectId}/preview")
public class PreviewController {
    private final PreviewLifecycleService previewLifecycleService;

    @GetMapping("/status")
    public PreviewLifecycleService.PreviewStatus getPreviewStatus(@PathVariable Long projectId) {
        return previewLifecycleService.getStatus(projectId);
    }
}
