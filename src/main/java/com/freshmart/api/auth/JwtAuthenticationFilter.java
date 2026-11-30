package com.freshmart.api.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.freshmart.api.exception.ApiExceptionHandler.ApiError;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Set;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    static final String AUTH_COOKIE = "authToken";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private final JwtTokenService jwt;
    private final AccessTokenRepository accessTokens;
    private final ObjectMapper mapper;
    private final String allowedOrigin;

    public JwtAuthenticationFilter(JwtTokenService jwt, AccessTokenRepository accessTokens, ObjectMapper mapper,
                                   @Value("${app.cors.allowed-origin}") String allowedOrigin) {
        this.jwt = jwt;
        this.accessTokens = accessTokens;
        this.mapper = mapper;
        this.allowedOrigin = allowedOrigin;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        if ("OPTIONS".equals(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        String header = request.getHeader("Authorization");
        boolean bearer = header != null && header.startsWith("Bearer ");
        String raw = bearer ? header.substring(7) : AuthController.cookieValue(request, AUTH_COOKIE);
        Claims claims = raw == null ? null : parseAccess(raw);
        if (claims != null) {
            var user = accessTokens.findActiveUser(claims.getId(), Long.valueOf(claims.getSubject()), Instant.now());
            if (user.isPresent()) {
                if (!bearer && !SAFE_METHODS.contains(request.getMethod())
                    && !allowedOrigin.equals(request.getHeader("Origin"))) {
                    response.setStatus(403);
                    response.setContentType("application/json");
                    mapper.writeValue(response.getOutputStream(), new ApiError(Instant.now(), 403, "Forbidden",
                        "Request origin is not allowed", request.getRequestURI()));
                    return;
                }
                var account = user.get();
                var auth = new UsernamePasswordAuthenticationToken(account.getId().toString(), claims.getId(),
                    List.of(new SimpleGrantedAuthority("ROLE_" + account.getRole())));
                SecurityContextHolder.getContext().setAuthentication(auth);
            }
        }
        chain.doFilter(request, response);
    }

    private Claims parseAccess(String raw) {
        try {
            Claims claims = jwt.parse(raw);
            if (!"access".equals(claims.get("purpose", String.class)) || claims.getId() == null) return null;
            Long.parseLong(claims.getSubject());
            return claims;
        } catch (JwtException | IllegalArgumentException ex) {
            return null;
        }
    }
}
