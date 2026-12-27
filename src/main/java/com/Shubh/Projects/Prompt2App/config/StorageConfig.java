package com.Shubh.Projects.Prompt2App.config;


import io.minio.MinioClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class StorageConfig {
    // Bucket names are shared by the project creation and file storage services.
    public static final String PROJECTS = "projects";
    public static final String TEMPLATES = "project-starters";

    // The trailing slash keeps v1 separate from prefixes like v10.
    public static final String REACT_TEMPLATE = "prompt2app-react-starter-v1/";

    @Value("${minio.url}")
    private String url;
    @Value("${minio.access-key}")
    private String accessKey;
    @Value("${minio.secret-key}")
    private String secretKey;

    @Bean
    MinioClient minioClient() {
        return MinioClient.builder()
                .endpoint(url)
                .credentials(accessKey, secretKey)
                .build();
    }
}
