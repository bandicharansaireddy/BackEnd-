package com.freshmart.api.auth;

import com.freshmart.api.auth.AuthDtos.*;
import com.freshmart.api.user.User;
import com.freshmart.api.user.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import io.jsonwebtoken.Claims;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@org.springframework.stereotype.Service
public class AuthWorkflowService {
    private static final String DUMMY_HASH = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";
    private final UserRepository users;
    private final RefreshSessionRepository sessions;
    private final AccessTokenRepository accessTokens;
    private final AuthenticationService authenticationService;
    private final PasswordResetOtpRepository resetOtps;
    private final PasswordResetRateLimitRepository rateLimits;
    private final OtpDelivery otpDelivery;
    private final PasswordEncoder passwords;
    private final JwtTokenService tokens;
    private final Duration refreshLifetime;
    private final String rateLimitKey;
    private final SecureRandom random = new SecureRandom();

    public AuthWorkflowService(UserRepository users, RefreshSessionRepository sessions, AccessTokenRepository accessTokens,
                          AuthenticationService authenticationService, PasswordResetOtpRepository resetOtps,
                          PasswordResetRateLimitRepository rateLimits,
                          OtpDelivery otpDelivery, PasswordEncoder passwords,
                          JwtTokenService tokens,
                          @Value("${app.jwt.refresh-days:30}") long refreshDays,
                          @Value("${app.jwt.secret}") String rateLimitKey) {
        this.users = users; this.sessions = sessions; this.resetOtps = resetOtps; this.rateLimits = rateLimits; this.otpDelivery = otpDelivery;
        this.passwords = passwords; this.tokens = tokens;
        this.accessTokens = accessTokens;
        this.authenticationService = authenticationService;
        this.rateLimitKey = rateLimitKey;
        if (refreshDays < 1 || refreshDays > 90) throw new IllegalStateException("Refresh lifetime must be 1 to 90 days");
        this.refreshLifetime = Duration.ofDays(refreshDays);
    }

    @Transactional
    public IssuedSession register(RegisterRequest request) {
        String email = request.email().trim().toLowerCase();
        if (users.existsByEmailIgnoreCase(email) || users.existsByMobile(request.mobile()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with those details already exists");
        User user = users.save(new User(request.fullName().trim(), email, request.mobile(), passwords.encode(request.password())));
        return authenticated(user, false);
    }

    @Transactional
    public IssuedSession login(LoginRequest request) {
        User user = authenticationService.authenticate(request);
        if (request.adminLogin() && !"ADMIN".equals(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return authenticated(user, request.cookieOnly());
    }

    @Transactional
    public IssuedSession refresh(String raw, boolean cookieOnly) {
        if (raw == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expired");
        String tokenHash = hash(raw);
        var owner = sessions.findOwnerByTokenHash(tokenHash).flatMap(users::findActiveForCartWrite);
        if (owner.isEmpty()) return null;
        RefreshSession current = sessions.findByTokenHashForUpdate(tokenHash).orElse(null);
        Instant now = Instant.now();
        if (current == null || !current.isValidAt(now) || !current.getUser().isActive()) {
            return null;
        }
        current.revoke(now);
        accessTokens.deleteForRefreshSession(current.getId());
        return authenticated(current.getUser(), cookieOnly);
    }

    @Transactional
    public void logout(String raw, String accessId) {
        if (raw != null) {
            String tokenHash = hash(raw);
            sessions.findOwnerByTokenHash(tokenHash).flatMap(users::findIdentityForUpdate)
                .flatMap(user -> sessions.findByTokenHashForUpdate(tokenHash)).ifPresent(session -> {
                    session.revoke(Instant.now());
                    accessTokens.deleteForRefreshSession(session.getId());
                });
        }
        if (accessId != null) accessTokens.deleteById(accessId);
    }

    @Transactional(readOnly = true)
    public UserView me(String principal) {
        Long userId;
        try { userId = Long.valueOf(principal); }
        catch (RuntimeException e) { throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"); }
        return UserView.from(users.findByIdAndActiveTrue(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required")));
    }

    @Transactional
    public MessageResponse forgotPassword(ForgotPasswordRequest request, String remoteAddress) {
        otpDelivery.requireAvailable();
        String ipHash = hashIp(remoteAddress);
        rateLimits.increment(ipHash, Instant.now().minusSeconds(900));
        if (rateLimits.findById(ipHash).map(PasswordResetRateLimit::getRequestCount).orElse(0) > 10)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Try again later");
        String email = request.email().trim().toLowerCase();
        users.findFirstByEmailIgnoreCaseOrMobile(email, email).filter(User::isActive).ifPresent(user -> {
            Instant now = Instant.now();
            if (resetOtps.findTopByUser_IdOrderByCreatedAtDesc(user.getId())
                .filter(previous -> previous.getCreatedAt() != null && previous.getCreatedAt().isAfter(now.minusSeconds(60))).isPresent()) return;
            resetOtps.findActiveForUpdate(user.getId()).forEach(otp -> otp.consume(now));
            int code = random.nextInt(1_000_000);
            String otp = String.format(java.util.Locale.ROOT, "%06d", code);
            resetOtps.save(new PasswordResetOtp(UUID.randomUUID().toString(), user, passwords.encode(otp), now.plusSeconds(300)));
            otpDelivery.deliver(email, otp);
        });
        return new MessageResponse("If the account exists, a verification code has been sent.");
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public ResetTokenResponse verifyOtp(VerifyOtpRequest request) {
        String email = request.email().trim().toLowerCase();
        User user = users.findFirstByEmailIgnoreCaseOrMobile(email, email).orElse(null);
        PasswordResetOtp otp = user == null ? null : resetOtps.findActiveForUpdate(user.getId()).stream().findFirst().orElse(null);
        Instant now = Instant.now();
        if (otp == null || !otp.canVerifyAt(now)) {
            passwords.matches(request.otp(), DUMMY_HASH);
            throw invalidOtp();
        }
        if (!otp.matches(request.otp(), passwords)) {
            otp.recordFailure(); resetOtps.save(otp);
            throw invalidOtp();
        }
        otp.markVerified(now); resetOtps.save(otp);
        return new ResetTokenResponse(tokens.issueReset(user.getId(), otp.getId()), 300);
    }

    @Transactional
    public MessageResponse resetPassword(ResetPasswordRequest request) {
        Claims claims;
        String otpId;
        Long userId;
        try {
            claims = tokens.parse(request.resetToken());
            if (!"password_reset".equals(claims.get("purpose", String.class))) throw invalidOtp();
            otpId = claims.get("otpId", String.class);
            userId = Long.valueOf(claims.getSubject());
        } catch (RuntimeException e) { throw invalidOtp(); }
        User user = users.findActiveForCartWrite(userId).orElseThrow(AuthWorkflowService::invalidOtp);
        PasswordResetOtp otp = resetOtps.findByIdForUpdate(otpId).orElseThrow(AuthWorkflowService::invalidOtp);
        Instant now = Instant.now();
        if (!otp.getUser().getId().equals(userId) || otp.getVerifiedAt() == null || otp.getConsumedAt() != null || !otp.getExpiresAt().isAfter(now)) throw invalidOtp();
        otp.consume(now); resetOtps.save(otp);
        user.setPasswordHash(passwords.encode(request.newPassword()));
        revokeAllSessions(userId, now);
        return new MessageResponse("Password updated. Please sign in again.");
    }

    @Transactional
    public void changePassword(ChangePasswordRequest request,
                                                String principal) {
        Long userId;
        try { userId = Long.valueOf(principal); }
        catch (RuntimeException e) { throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"); }
        User user = users.findActiveForCartWrite(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
        if (!passwords.matches(request.currentPassword(), user.getPasswordHash()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect");
        user.setPasswordHash(passwords.encode(request.newPassword()));
        revokeAllSessions(userId, Instant.now());
    }

    private IssuedSession authenticated(User user, boolean cookieOnly) {
        byte[] bytes = new byte[48];
        random.nextBytes(bytes);
        String rawRefresh = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = Instant.now();
        var refreshSession = new RefreshSession(UUID.randomUUID().toString(), user, hash(rawRefresh),
            now.plus(refreshLifetime));
        refreshSession = sessions.save(refreshSession);
        String id = UUID.randomUUID().toString();
        long lifetime = JwtTokenService.SESSION_SECONDS;
        String jwt = tokens.issueSession(user.getId(), user.getUsername(), user.getRole(), id, now, lifetime);
        accessTokens.save(new AccessToken(id, refreshSession, user, now.plusSeconds(lifetime)));
        long responseLifetime = cookieOnly ? lifetime : tokens.accessLifetimeSeconds();
        String bearer = cookieOnly ? null : tokens.issueSession(user.getId(), user.getUsername(), user.getRole(), id,
            now, responseLifetime);
        AuthResponse body = new AuthResponse(bearer, cookieOnly ? null : "Bearer", responseLifetime,
            user.getUsername(), user.getRole(), cookieOnly ? null : UserView.from(user));
        return new IssuedSession(body, rawRefresh, refreshLifetime, jwt, Duration.ofSeconds(lifetime));
    }

    record IssuedSession(AuthResponse body, String refresh, Duration refreshAge, String access, Duration accessAge) { }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void revokeIdentityCredentials(Long userId) {
        Instant now = Instant.now();
        revokeAllSessions(userId, now);
        resetOtps.consumeForUser(userId, now);
    }

    private void revokeAllSessions(Long userId, Instant now) {
        sessions.revokeForUser(userId, now);
        accessTokens.deleteForUser(userId);
    }
    private static ResponseStatusException invalidOtp() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired verification code");
    }

    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException("Required hash algorithm unavailable", e); }
    }
    private String hashIp(String ip) {
        try {
            byte[] key = Base64.getDecoder().decode(rateLimitKey);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(ip.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException("Unable to apply password-reset rate limit", e); }
    }
}
