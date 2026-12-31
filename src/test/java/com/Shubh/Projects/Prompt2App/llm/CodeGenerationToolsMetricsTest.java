package com.Shubh.Projects.Prompt2App.llm;

import com.Shubh.Projects.Prompt2App.dto.project.file.FileContentResponse;
import com.Shubh.Projects.Prompt2App.llm.tools.CodeGenerationTools;
import com.Shubh.Projects.Prompt2App.service.GenerationMetrics;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CodeGenerationToolsMetricsTest {
    @Test
    void repeatedReadBatchesAreScopedToEachAttempt() {
        var registry = new SimpleMeterRegistry();
        var metrics = new GenerationMetrics(registry);
        var files = mock(ProjectFileService.class);
        when(files.getFileContent(eq(3L), anyString())).thenAnswer(call ->
                new FileContentResponse(call.getArgument(1), "content"));

        var tools = new CodeGenerationTools(files, 3L, metrics);
        tools.readFiles(List.of("src/App.tsx", "src/main.tsx"));
        tools.readFiles(List.of("/src/main.tsx", "src/App.tsx"));
        new CodeGenerationTools(files, 3L, metrics).readFiles(List.of("src/App.tsx", "src/main.tsx"));

        assertEquals(6, registry.get("prompt2app.tool.file_reads").tag("result", "requested").counter().count());
        assertEquals(2, registry.get("prompt2app.tool.read_batches").tag("result", "first").counter().count());
        assertEquals(1, registry.get("prompt2app.tool.read_batches").tag("result", "repeated").counter().count());
    }
}
