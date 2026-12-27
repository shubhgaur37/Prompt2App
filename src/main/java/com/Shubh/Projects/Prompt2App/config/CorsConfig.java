package com.Shubh.Projects.Prompt2App.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig {

    @Bean
    public WebMvcConfigurer corsConfigurer() {
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                registry.addMapping("/**")
                        // An origin contains the scheme, hostname and port. The React dev
                        // server and Spring Boot API run on different ports during development.
                        .allowedOrigins("http://localhost:5173", "http://localhost:5174")
                        // Browsers use OPTIONS to check permission before certain cross-origin requests.
                        .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH")
                        .allowedHeaders("*") // Includes Authorization (Bearer JWT) and Content-Type.
                        // Allow credentials such as cookies from the explicitly allowed origins.
                        .allowCredentials(true);
            }
        };
    }
}
