package com.Shubh.Projects.Prompt2App.config;

import com.Shubh.Projects.Prompt2App.entity.User;
import com.Shubh.Projects.Prompt2App.repository.UserRepository;
import com.Shubh.Projects.Prompt2App.security.AuthUtil;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

import java.util.Optional;


// todo: check modified by auditing later in ProjectFiles
@Configuration
@EnableJpaAuditing
public class AuditingConfig {

    @Bean
    public AuditorAware<User> auditorAware(AuthUtil authUtil, UserRepository userRepository) {
        return () -> Optional.of(userRepository.getReferenceById(authUtil.getCurrentUserId()));
    }
}