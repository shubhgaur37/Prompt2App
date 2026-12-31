package com.Shubh.Projects.Prompt2App.llm.tools;

import com.Shubh.Projects.Prompt2App.dto.project.file.FileContentResponse;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import com.Shubh.Projects.Prompt2App.service.GenerationMetrics;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Create one instance per generation request. Spring would share a default
 * {@code @Component} singleton across requests, but each request has its own authorized project ID.
 * The constructor binds that ID to this instance while reusing the shared ProjectFileService.
 * Only file paths are exposed to the model, so it cannot choose another project ID.
 */
@Slf4j
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class CodeGenerationTools {
    ProjectFileService projectFileService;
    Long projectId;
    GenerationMetrics metrics;
    Set<List<String>> seenReadBatches = ConcurrentHashMap.newKeySet();

    // TODO: Limit tool calls and file reads per generation to bound repeated reads and token usage.
    @Tool(name = "Read_Files", description = """
            Read Files retrieves the contents of existing project files.
            Use each file's exact project-relative path as shown in the file tree.
            Never request a path that is absent from the file tree.
            """)
    public List<String> readFiles(
            @ToolParam(description = """
                    List of project-relative file paths copied exactly from the current file tree.
                    Example: ["src/App.tsx", "src/components/ui/button.tsx"]
                    """)
            List<String> paths) {

        log.info("Read_Files invoked | projectId={} requested={}", projectId, paths.size());
        // Count repeated requests for the same set of paths within this attempt.
        // A new repair attempt gets a fresh set because its saved files may have changed.
        List<String> batch = paths.stream().map(path -> path.startsWith("/") ? path.substring(1) : path)
                .distinct().sorted().toList();
        metrics.fileReadStarted(paths.size(), !seenReadBatches.add(batch));
        List<String> result = new ArrayList<>();
        int missing = 0;

        for (String path : paths) {
            try {
                // The file service handles the leading slash for both HTTP and tool requests.
                FileContentResponse file = projectFileService.getFileContent(projectId, path);
                result.add("""
                        -----START OF FILE: %s\n-----
                        %s
                        \n-----END OF FILE: %s-----
                        """.formatted(file.path(), file.content(), file.path()));
            } catch (ResourceNotFoundException e) {
                // Keep one result per requested path and continue reading the rest of the batch.
                missing++;
                metrics.fileReadMissing();
                // A model-supplied CR or LF could make one warning look like multiple log entries.
                // Sanitize only the log value so the model can identify the exact path it requested.
                String logPath = path.replace('\r', '_').replace('\n', '_');
                log.warn("Read_Files missing file | projectId={} path={}", projectId, logPath);
                result.add("File not found: " + path);
            }
        }

        log.debug("Read_Files completed | read={} missing={}",
                result.size() - missing, missing);
        return result;
    }
}
