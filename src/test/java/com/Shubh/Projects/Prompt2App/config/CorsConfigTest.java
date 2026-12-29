package com.Shubh.Projects.Prompt2App.config;

import com.Shubh.Projects.Prompt2App.controller.ProjectController;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import com.Shubh.Projects.Prompt2App.security.JWTAuthFilter;
import com.Shubh.Projects.Prompt2App.security.SecurityConfig;
import com.Shubh.Projects.Prompt2App.service.DeploymentService;
import com.Shubh.Projects.Prompt2App.service.ProjectService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ProjectController.class)
@Import({CorsConfig.class, SecurityConfig.class, JWTAuthFilter.class, CorsConfigTest.TestSecurity.class})
class CorsConfigTest {

    @TestConfiguration
    @EnableWebSecurity
    static class TestSecurity {
        // Activate the security infrastructure in the MVC slice, as Boot does in the full app.
    }

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    AuthUtil authUtil;

    @MockitoBean
    ProjectService projectService;

    @MockitoBean
    DeploymentService deploymentService;

    @Test
    void allowsPreflightFromBothFrontendDevelopmentOriginsWithoutJwt() throws Exception {
        for (String origin : new String[]{"http://localhost:5173", "http://localhost:5174"}) {
            mockMvc.perform(options("/api/projects")
                            .header("Origin", origin)
                            .header("Access-Control-Request-Method", "POST")
                            .header("Access-Control-Request-Headers", "Authorization, Content-Type"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", origin))
                    .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
        }
    }

    @Test
    void rejectsAnUnlistedOrigin() throws Exception {
        mockMvc.perform(options("/api/projects")
                        .header("Origin", "http://localhost:9999")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void allowedOriginStillRequiresJwtForProtectedRequests() throws Exception {
        mockMvc.perform(get("/api/projects").header("Origin", "http://localhost:5173"))
                .andExpect(status().is4xxClientError())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }
}
