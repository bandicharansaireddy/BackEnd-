package com.freshmart.api.auth;

import com.freshmart.api.auth.AuthDtos.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private static final String REFRESH_COOKIE = "freshmart_refresh";
    private final AuthWorkflowService workflow;
    private final String allowedOrigin;
    private final boolean secureCookie;

    public AuthController(AuthWorkflowService workflow,
                          @Value("${app.cors.allowed-origin}") String allowedOrigin,
                          @Value("${app.jwt.refresh-secure:false}") boolean secureCookie) {
        this.workflow = workflow;
        this.allowedOrigin = allowedOrigin;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        return response(workflow.register(request));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest servletRequest) {
        if (request.adminLogin()) requireBrowserOrigin(servletRequest);
        return response(workflow.login(request));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(HttpServletRequest request,
                                               @RequestParam(defaultValue = "false") boolean cookieOnly) {
        requireBrowserOrigin(request);
        var session = workflow.refresh(cookieValue(request, REFRESH_COOKIE), cookieOnly);
        return session == null ? ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO)).build() : response(session);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, Authentication authentication) {
        requireBrowserOrigin(request);
        String accessId = authentication != null && authentication.getCredentials() instanceof String id ? id : null;
        workflow.logout(cookieValue(request, REFRESH_COOKIE), accessId);
        return clearCookies();
    }

    @GetMapping("/me")
    public UserView me(Authentication authentication) {
        return workflow.me(principal(authentication));
    }

    @PostMapping("/forgot-password")
    public MessageResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest servletRequest) {
        return workflow.forgotPassword(request, servletRequest.getRemoteAddr());
    }

    @PostMapping("/verify-otp")
    public ResetTokenResponse verifyOtp(@Valid @RequestBody VerifyOtpRequest request) {
        return workflow.verifyOtp(request);
    }

    @PostMapping("/reset-password")
    public MessageResponse resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        return workflow.resetPassword(request);
    }

    @PutMapping("/change-password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request,
                                               Authentication authentication) {
        workflow.changePassword(request, principal(authentication));
        return clearCookies();
    }

    private ResponseEntity<AuthResponse> response(AuthWorkflowService.IssuedSession session) {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE,
            refreshCookie(session.refresh(), session.refreshAge()),
            accessCookie(session.access(), session.accessAge())).body(session.body());
    }

    private ResponseEntity<Void> clearCookies() {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE,
            refreshCookie("", Duration.ZERO), accessCookie("", Duration.ZERO)).build();
    }

    private String accessCookie(String value, Duration maxAge) {
        return cookie(JwtAuthenticationFilter.AUTH_COOKIE, value, "/", maxAge);
    }

    private String refreshCookie(String value, Duration maxAge) {
        return cookie(REFRESH_COOKIE, value, "/api/auth", maxAge);
    }

    private String cookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value).httpOnly(true).secure(secureCookie)
            .sameSite("Strict").path(path).maxAge(maxAge).build().toString();
    }

    private void requireBrowserOrigin(HttpServletRequest request) {
        if (!allowedOrigin.equals(request.getHeader("Origin")))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Request origin is not allowed");
    }

    static String principal(Authentication authentication) {
        return authentication == null ? null : authentication.getName();
    }

    static String cookieValue(HttpServletRequest request, String name) {
        if (request.getCookies() == null) return null;
        for (var cookie : request.getCookies()) if (name.equals(cookie.getName())) return cookie.getValue();
        return null;
    }
}
