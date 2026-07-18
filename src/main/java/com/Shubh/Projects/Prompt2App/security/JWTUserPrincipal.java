package com.Shubh.Projects.Prompt2App.security;

import org.springframework.security.core.GrantedAuthority;

import java.util.List;

public record JWTUserPrincipal(
        Long userId,
        String username,
        List<GrantedAuthority> authorities
) {
}
