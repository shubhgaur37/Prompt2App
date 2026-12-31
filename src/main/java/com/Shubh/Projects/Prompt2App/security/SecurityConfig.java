package com.Shubh.Projects.Prompt2App.security;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.IpAddressAuthorizationManager;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@RequiredArgsConstructor
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final JWTAuthFilter jwtAuthFilter;

    // @EnableWebSecurity Not required as FilterChain set by spring-boot autoconfiguration
    // using the bean below
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity httpSecurity) throws Exception {
        return httpSecurity
                // Reuse MVC's CorsConfig before JWT authentication. Browser preflight
                // requests do not carry the actual request's Bearer token.
                .cors(Customizer.withDefaults())
                .csrf(csrfConfig -> csrfConfig.disable())
                .sessionManagement(sessionConfig ->
                        sessionConfig.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routeConfig ->
                        routeConfig.requestMatchers("/api/auth/**").permitAll()
                                .requestMatchers("/webhooks/payments").permitAll()
                                // Allow monitoring scrapes and keep management changes local.
                                .requestMatchers("/actuator/health", "/actuator/info", "/actuator/prometheus").permitAll()
                                .requestMatchers("/actuator/refresh").access(IpAddressAuthorizationManager.hasIpAddress("127.0.0.1")) // why this
                                // Explicitly lock remaining routes to ensure clear code readability
                                // and prevent accidental exposure if custom security filters are added later.
                                .anyRequest().authenticated())
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration) {
        return authenticationConfiguration.getAuthenticationManager();
    }
}
