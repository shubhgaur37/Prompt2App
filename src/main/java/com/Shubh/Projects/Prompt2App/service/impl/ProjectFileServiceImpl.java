package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.project.file.FileContentResponse;
import com.Shubh.Projects.Prompt2App.dto.project.file.FileNodeResponse;
import com.Shubh.Projects.Prompt2App.repository.ProjectFileRepository;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
@FieldDefaults(makeFinal = true,level = AccessLevel.PRIVATE)
public class ProjectFileServiceImpl implements ProjectFileService {
    ProjectFileRepository projectFileRepository;

    @Override
    public List<FileNodeResponse> getFileTree(Long projectId, Long userId) {
        return List.of();
    }

    @Override
    public FileContentResponse getFileContent(Long projectId, String path, Long userId) {
        return null;
    }

    @Override
    public void saveProjectFile(Long projectId, String filePath, String content) {
        log.info("Saving File : {}", filePath);
        return;
    }
}
