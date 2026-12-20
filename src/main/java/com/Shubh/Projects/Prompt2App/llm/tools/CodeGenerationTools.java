package com.Shubh.Projects.Prompt2App.llm.tools;

import com.Shubh.Projects.Prompt2App.dto.project.file.FileContentResponse;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.List;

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

    /**
     * Circuit Breaking Yet to implement to prevent hallucination of LLM
     */
    // TODO: Limit tool calls and file reads per generation to prevent
    // excessive token usage and repeated calls caused by LLM hallucinations.

    // Keep projectId out of the tool parameters. The model could supply another project's ID
    // and read files outside the project authorized for this request. Use the constructor ID instead.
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
        List<String> result = new ArrayList<>();
        int missing = 0;

        for (String path : paths) {
            String cleanPath = path.startsWith("/") ? path.substring(1) : path;
            try {
                FileContentResponse file = projectFileService.getFileContent(projectId, cleanPath);
                result.add("""
                        -----START OF FILE: %s\n-----
                        %s
                        \n-----END OF FILE: %s-----
                        """.formatted(file.path(), file.content(), file.path()));
            } catch (ResourceNotFoundException e) {
                // Without this per-file catch, one missing path would abort the batch
                // before the model receives earlier results or the remaining files are read.
                missing++;
                log.warn("Read_Files missing file | projectId={} path={}", projectId,
                        cleanPath.replace('\n', '_').replace('\r', '_'));
                result.add("File not found: " + cleanPath);
            }
        }

        log.debug("Read_Files completed | read={} missing={}",
                result.size() - missing, missing);
        return result;
    }
}
