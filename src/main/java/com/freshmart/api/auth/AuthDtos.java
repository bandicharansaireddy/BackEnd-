package com.freshmart.api.auth;

import jakarta.validation.constraints.*;
import java.time.Instant;

public final class AuthDtos {
    private AuthDtos() { }

    public record RegisterRequest(
        @NotBlank @Size(min = 3, max = 100) String fullName,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Pattern(regexp = "[0-9]{10}") String mobile,
        @NotBlank @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,72}$") String password,
        @NotBlank @Size(max = 72) String confirmPassword) {
        @AssertTrue(message = "Passwords must match")
        public boolean isPasswordConfirmed() { return password != null && password.equals(confirmPassword); }
        @AssertTrue(message = "Full name must contain at least three non-space characters")
        public boolean isFullNameValid() { return fullName != null && fullName.trim().length() >= 3; }
    }

    public static final String USERNAME_PATTERN = "[a-zA-Z0-9][a-zA-Z0-9_-]{2,39}";

    public record UsernameRegistration(
        @NotBlank @Pattern(regexp = USERNAME_PATTERN) String username,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{6,72}$") String password,
        @Size(max = 100) String fullName,
        @Pattern(regexp = "[0-9]{10}") String mobile) { }

    public record UserIdentity(String username, String role) {
        static UserIdentity from(com.freshmart.api.user.User user) {
            return new UserIdentity(user.getUsername(), user.getRole());
        }
    }

    public record LoginRequest(@Size(max = 254) String identifier, @Size(max = 254) String username,
                               @NotBlank @Size(max = 72) String password, Boolean admin) {
        public boolean adminLogin() { return Boolean.TRUE.equals(admin); }
        @AssertTrue(message = "Enter a username or an email/mobile identifier")
        public boolean isIdentifierValid() {
            boolean hasUsername = username != null && !username.isBlank();
            boolean hasIdentifier = identifier != null && !identifier.isBlank();
            return adminLogin() ? hasUsername && !hasIdentifier : hasUsername != hasIdentifier;
        }
        public boolean cookieOnly() { return username != null && !username.isBlank(); }
    }
    public record ForgotPasswordRequest(@NotBlank @Email @Size(max = 254) String email) { }
    public record VerifyOtpRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Pattern(regexp = "[0-9]{6}") String otp) { }
    public record ResetPasswordRequest(@NotBlank String resetToken,
        @NotBlank @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,72}$") String newPassword,
        @NotBlank @Size(max = 72) String confirmPassword) {
        @AssertTrue(message = "Passwords must match") public boolean isPasswordConfirmed() { return newPassword != null && newPassword.equals(confirmPassword); }
    }
    public record ChangePasswordRequest(@NotBlank @Size(max = 72) String currentPassword,
        @NotBlank @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,72}$") String newPassword,
        @NotBlank @Size(max = 72) String confirmPassword) {
        @AssertTrue(message = "Passwords must match") public boolean isPasswordConfirmed() { return newPassword != null && newPassword.equals(confirmPassword); }
    }
    public record ResetTokenResponse(String resetToken, long expiresInSeconds) { }
    public record UserView(Long id, String username, String fullName, String email, String mobile, String role, Instant createdAt) {
        static UserView from(com.freshmart.api.user.User u) { return new UserView(u.getId(), u.getUsername(), u.getFullName(), u.getEmail(), u.getMobile(), u.getRole(), u.getCreatedAt()); }
    }
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record AuthResponse(String accessToken, String tokenType, long expiresInSeconds,
                               String username, String role, UserView user) { }
    public record MessageResponse(String message) { }
}
