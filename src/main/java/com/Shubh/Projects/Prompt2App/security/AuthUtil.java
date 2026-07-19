package com.Shubh.Projects.Prompt2App.security;


import com.Shubh.Projects.Prompt2App.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;

@Component
public class AuthUtil {

    @Value("${jwt.secret-key}")
    private String secretKey;


    public String generateAccessToken(User user) {
        return Jwts.builder()
                .subject(user.getUsername())
                .claim("userId", user.getId())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 1000 * 60 * 10)) // JWT valid for 10 minutes
                .signWith(getSecretKey())
                .compact();
    }

    public JWTUserPrincipal validateAccessToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(getSecretKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();

        Long userId = claims.get("userId", Long.class); // already stored as Long inside JWT payload
        String username = claims.getSubject();
        return new JWTUserPrincipal(userId, username, new ArrayList<>());

    }

    /**
     * Returns the ID of the currently authenticated user.
     * <p>
     * All protected API requests in this application are authenticated using
     * application-issued JWT access tokens, so the authenticated principal is
     * expected to be a JWTUserPrincipal.
     * <p>
     * The null check is a defensive safeguard. Under normal execution of a
     * protected endpoint, Spring Security populates the SecurityContext before
     * the controller is invoked, so the Authentication should never be null.
     * However, this method may also be called from unauthenticated contexts
     * (e.g. permitAll endpoints, tests, scheduled tasks, or misconfigured
     * security), in which case a descriptive AuthenticationCredentialsNotFoundException
     * is thrown instead of a NullPointerException.
     */
    public Long getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        // Pattern matching for instanceof checks only the runtime type of the
        // principal (not its fields). If the principal is a JWTUserPrincipal,
        // it is automatically cast and assigned to the local variable
        // 'userPrincipal', which can be used below without an explicit cast.
        if (authentication == null || !(authentication.getPrincipal() instanceof JWTUserPrincipal userPrincipal))
            throw new AuthenticationCredentialsNotFoundException("No JWT Found");

        return userPrincipal.userId();
    }

    private SecretKey getSecretKey() {
        return Keys.hmacShaKeyFor(secretKey.getBytes(StandardCharsets.UTF_8));
    }
}
