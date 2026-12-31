package com.Shubh.Projects.Prompt2App.service.impl;

import com.Shubh.Projects.Prompt2App.controller.FileController;
import com.Shubh.Projects.Prompt2App.entity.Project;
import com.Shubh.Projects.Prompt2App.entity.ProjectFile;
import com.Shubh.Projects.Prompt2App.errors.ResourceNotFoundException;
import com.Shubh.Projects.Prompt2App.mapper.ProjectFileMapper;
import com.Shubh.Projects.Prompt2App.repository.ProjectFileRepository;
import com.Shubh.Projects.Prompt2App.repository.ProjectRepository;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MinioClient;
import okhttp3.Headers;
import org.junit.jupiter.api.Test;
import org.springframework.http.ContentDisposition;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectFileDownloadTest {
    private final ProjectFileRepository files = mock(ProjectFileRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final MinioClient minioClient = mock(MinioClient.class);
    private final ProjectFileServiceImpl service = new ProjectFileServiceImpl(files, projects,
            mock(UserRepository.class), minioClient, mock(ProjectFileMapper.class));

    @Test
    void downloadsRelativePathsAndPreservesBinaryContents() throws Exception {
        when(projects.findByIdAndDeletedAtIsNull(3L)).thenReturn(Optional.of(new Project()));
        when(files.findAllByProjectIdAndProjectDeletedAtIsNull(3L)).thenReturn(List.of(
                projectFile("src/App.tsx"), projectFile("public/image.png")));
        byte[] source = "export default 42;\n".getBytes(StandardCharsets.UTF_8);
        byte[] binary = {(byte) 0x89, 0x50, (byte) 0xff, 0x00};
        when(minioClient.getObject(any(GetObjectArgs.class))).thenAnswer(invocation -> {
            GetObjectArgs args = invocation.getArgument(0);
            byte[] contents = switch (args.object()) {
                case "3/src/App.tsx" -> source;
                case "3/public/image.png" -> binary;
                default -> throw new AssertionError("Unexpected object key: " + args.object());
            };
            return new GetObjectResponse(new Headers.Builder().build(), "projects", "", args.object(),
                    new ByteArrayInputStream(contents));
        });

        var mvc = MockMvcBuilders.standaloneSetup(new FileController(service)).build();
        var response = mvc.perform(get("/api/projects/3/download"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertEquals("application/zip", response.getContentType());
        assertEquals("project-3.zip", ContentDisposition.parse(response.getHeader("Content-Disposition")).getFilename());
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            assertEquals("src/App.tsx", zip.getNextEntry().getName());
            assertArrayEquals(source, zip.readAllBytes());
            assertEquals("public/image.png", zip.getNextEntry().getName());
            assertArrayEquals(binary, zip.readAllBytes());
            assertNull(zip.getNextEntry());
        }
    }

    @Test
    void rejectsArchivePathsOutsideTheProjectDirectory() {
        when(projects.findByIdAndDeletedAtIsNull(3L)).thenReturn(Optional.of(new Project()));
        when(files.findAllByProjectIdAndProjectDeletedAtIsNull(3L)).thenReturn(List.of(projectFile("../outside.txt")));

        assertThrows(IllegalStateException.class, () -> service.downloadProjectZip(3L));
        verifyNoInteractions(minioClient);
    }

    @Test
    void rejectsDownloadsForMissingOrDeletedProjects() {
        when(projects.findByIdAndDeletedAtIsNull(3L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.downloadProjectZip(3L));
        verifyNoInteractions(files, minioClient);
    }

    private ProjectFile projectFile(String path) {
        return ProjectFile.builder().path(path).minIoObjectKey("3/" + path).build();
    }
}
