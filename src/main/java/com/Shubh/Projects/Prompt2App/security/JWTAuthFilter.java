package com.Shubh.Projects.Prompt2App.security;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;

@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Slf4j
@Component
public class JWTAuthFilter extends OncePerRequestFilter {
    AuthUtil authUtil;
    HandlerExceptionResolver handlerExceptionResolver;

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        // Spring MVC can redispatch the same request on another thread when streaming ends.
        // Recheck the JWT so authorization has a principal even if the thread's context is empty.
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        log.info("Incoming Request Endpoint: {}", request.getRequestURI());

        String requestHeaderToken = request.getHeader("Authorization");

        if (requestHeaderToken == null || !requestHeaderToken.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        // fetch the JWT token
        String jwtToken = requestHeaderToken.split("Bearer ")[1];


        try {
            // Validate the JWT and reconstruct the authenticated principal.
            JWTUserPrincipal user = authUtil.validateAccessToken(jwtToken);

            // validateAccessToken() either returns a fully reconstructed principal or
            // throws an exception if the JWT is invalid. It never returns null, so the
            // only remaining check is whether another authentication has already been
            // established for this request.
            if (SecurityContextHolder.getContext().getAuthentication() == null) {
                UsernamePasswordAuthenticationToken authenticationToken =
                        new UsernamePasswordAuthenticationToken(
                                user,
                                null,
                                user.authorities()
                        );

                SecurityContextHolder.getContext().setAuthentication(authenticationToken);
            }
            // Continue processing the request after successful authentication.
            filterChain.doFilter(request, response);

        } catch (JwtException ex) {

            // Only JWT authentication failures are handled here (expired, malformed,
            // invalid signature, etc.). These occur before the request reaches the
            // controller, so we delegate to the global exception resolver to return a
            // consistent JSON error response.
            //
            // We intentionally do not catch Exception here. Doing so would intercept
            // all exceptions thrown during downstream request processing (controller,
            // service, repository, etc.), preventing them from propagating naturally
            // through Spring MVC's exception handling pipeline.
            handlerExceptionResolver.resolveException(request, response, null, ex);
        }

    }
}
