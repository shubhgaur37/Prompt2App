package com.Shubh.Projects.Prompt2App.llm.tools;

import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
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
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class CodeGenerationTools {
    ProjectFileService projectFileService;
    Long projectId;

    /** Circuit Breaking Yet to implement to prevent hallucination of LLM*/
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

        List<String> result = new ArrayList<>();

        // get file content for each file
        for (String path: paths){
            String cleanPath = path.startsWith("/") ? path.substring(1) : path;
            String content = projectFileService.getFileContent(projectId, path).content();

            result.add(String.format("\n-----START OF FILE : %s\n%s-----END OF FILE",cleanPath,content));
        }

        return result;
    }
}
