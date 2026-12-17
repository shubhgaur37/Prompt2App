package com.Shubh.Projects.Prompt2App.service;

import com.Shubh.Projects.Prompt2App.dto.project.file.FileContentResponse;
import com.Shubh.Projects.Prompt2App.dto.project.file.FileNodeResponse;

import java.util.List;

public interface ProjectFileService {
    List<FileNodeResponse> getFileTree(Long projectId, Long userId);

    FileContentResponse getFileContent(Long projectId, String path, Long userId);

    // added userId, due to async nature of the call
    void saveProjectFile(Long projectId, Long userId, String filePath, String content);
}
