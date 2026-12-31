package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.dto.project.file.FileContentResponse;
import com.Shubh.Projects.Prompt2App.dto.project.file.FileNodeResponse;
import com.Shubh.Projects.Prompt2App.entity.Project;
import com.Shubh.Projects.Prompt2App.entity.ProjectFile;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.mapper.ProjectFileMapper;
import com.Shubh.Projects.Prompt2App.repository.ProjectFileRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.service.ProjectFileService;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.errors.ErrorResponseException;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.Shubh.Projects.Prompt2App.config.StorageConfig.PROJECTS;

@Service
@RequiredArgsConstructor
@Slf4j
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class ProjectFileServiceImpl implements ProjectFileService {
    ProjectFileRepository projectFileRepository;
    ProjectRepository projectRepository;
    UserRepository userRepository;
    MinioClient minioClient;
    ProjectFileMapper projectFileMapper;

    @Override
    public List<FileNodeResponse> getFileTree(Long projectId) {
        return projectFileRepository.findAllByProjectIdAndProjectDeletedAtIsNull(projectId)
                .stream()
                .map(projectFileMapper::toFileNodeResponse)
                .toList();
    }

    @Override
    public FileContentResponse getFileContent(Long projectId, String path) {
        String cleanPath = normalizePath(path);
        // Resolve the stored key within this active project before reading from MinIO.
        ProjectFile file = projectFileRepository
                .findByProjectIdAndPathAndProjectDeletedAtIsNull(projectId, cleanPath)
                .orElseThrow(() -> new ResourceNotFoundException("Project file", path));

        try (InputStream stream = minioClient.getObject(GetObjectArgs.builder()
                .bucket(PROJECTS)
                .object(file.getMinIoObjectKey())
                .build())) {
            String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return new FileContentResponse(file.getPath(), content);
        } catch (Exception e) {
            if (e instanceof ErrorResponseException error && "NoSuchKey".equals(error.errorResponse().code())) {
                throw new ResourceNotFoundException("Project file", path);
            }
            throw new IllegalStateException("Failed to read project file", e);
        }
    }

    @Override
    public byte[] downloadProjectZip(Long projectId) {
        projectRepository.findByIdAndDeletedAtIsNull(projectId).orElseThrow(
                () -> new ResourceNotFoundException("Project", projectId.toString())
        );
        List<ProjectFile> files = projectFileRepository.findAllByProjectIdAndProjectDeletedAtIsNull(projectId);
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(archive)) {
            for (ProjectFile file : files) {
                String path = normalizePath(file.getPath());
                if (path.isEmpty()) continue; // An empty root folder marker is the archive root itself.
                // ZIP entries must stay inside the extracted project directory.
                if (path.startsWith("/") || path.contains("\\") || path.matches("^[A-Za-z]:.*")
                        || Arrays.stream(path.split("/")).anyMatch(part -> part.isEmpty() || part.equals(".") || part.equals(".."))) {
                    throw new IllegalStateException("Invalid archive file path: " + path);
                }
                zip.putNextEntry(new ZipEntry(path));
                // Copy the original bytes from MinIO to preserve both source files and binary assets.
                try (InputStream stream = minioClient.getObject(GetObjectArgs.builder()
                        .bucket(PROJECTS)
                        .object(file.getMinIoObjectKey())
                        .build())) {
                    stream.transferTo(zip);
                }
                zip.closeEntry();
            }
        } catch (Exception e) {
            log.error("Failed to create ZIP for project {}", projectId, e);
            throw new IllegalStateException("Failed to download project files", e);
        }
        // Return the completed ZIP so a failed file read cannot send a partial archive.
        return archive.toByteArray();
    }

    @Override
    @Transactional // rollback db persistence if MinIO save failed.
    public void saveProjectFile(Long projectId, Long userId, String path, String content) {
        // The project may have been deleted while the AI was streaming.
        Project project = projectRepository.findByIdAndDeletedAtIsNull(projectId).orElseThrow(
                () -> new ResourceNotFoundException("Project", projectId.toString())
        );

        // Both /src/App.tsx and src/App.tsx map to the same key, e.g. 101/src/App.tsx.
        String cleanPath = normalizePath(path);
        String objectKey = projectId + "/" + cleanPath;

        try {
            // MinIO needs the UTF-8 byte count, which can differ from String.length().
            byte[] contentBytes = content.getBytes(StandardCharsets.UTF_8);
            InputStream inputStream = new ByteArrayInputStream(contentBytes);
            // bucket needs creation before saving
            var user = userRepository.getReferenceById(userId);
            // Only new files get a creator. Edits preserve the original createdBy.
            ProjectFile file = projectFileRepository.findByProjectIdAndPath(projectId, cleanPath)
                    .orElseGet(() -> ProjectFile.builder()
                            .project(project)
                            .path(cleanPath)
                            .minIoObjectKey(objectKey)
                            .createdBy(user)
                            .build());


            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(PROJECTS)
                            .object(objectKey)
                            // -1 lets the SDK choose the multipart upload part size.
                            .stream(inputStream, contentBytes.length, -1)
                            .contentType(determineContentType(path))
                            .build());


            // Overwriting the same MinIO key can leave every mapped field unchanged.
            // Set updatedAt explicitly so Hibernate detects the edit and issues an UPDATE.
            file.setUpdatedAt(Instant.now());
            file.setUpdatedBy(user);
            projectFileRepository.save(file);
            log.info("Saved file: {}", objectKey);
        } catch (Exception e) {
            // The database transaction cannot roll back an upload that MinIO already accepted.
            log.error("Failed to save file {}/{}", projectId, cleanPath, e);
            throw new RuntimeException("File save failed", e);
        }
    }

    // The MIME type describes the stored bytes to clients via the HTTP Content-Type header.
    // MinIO Console may still show "Preview unavailable" for TSX even after a successful upload.
    private String determineContentType(String path) {
        String type = URLConnection.guessContentTypeFromName(path);
        if (type != null) return type;

        // Local mappings cover project extensions the JDK may not recognize, such as .tsx.
        if (path.endsWith(".jsx") || path.endsWith(".ts") || path.endsWith(".tsx")) return "text/javascript";
        if (path.endsWith(".json")) return "application/json";
        if (path.endsWith(".css")) return "text/css";

        return "text/plain";
    }

    private String normalizePath(String path) {
        return path.startsWith("/")
                ? path.substring(1)
                : path;
    }
}
