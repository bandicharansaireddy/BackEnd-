package com.freshmart.api.admin;

import com.freshmart.api.auth.AccessTokenRepository;
import com.freshmart.api.auth.AuthDtos;
import com.freshmart.api.auth.AuthWorkflowService;
import com.freshmart.api.user.User;
import com.freshmart.api.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Locale;

@RestController
@RequestMapping({"/api/admin/user", "/admin/user"})
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {
    private final UserRepository users;
    private final AuthWorkflowService auth;
    private final AccessTokenRepository accessTokens;

    public AdminUserController(UserRepository users, AuthWorkflowService auth, AccessTokenRepository accessTokens) {
        this.users = users;
        this.auth = auth;
        this.accessTokens = accessTokens;
    }

    public record UserDetails(Long id, String username, String email, String role, Instant joiningDate) {
        static UserDetails from(User user) {
            return new UserDetails(user.getId(), user.getUsername(), user.getEmail(), user.getRole(), user.getCreatedAt());
        }
    }

    public record ModifyUser(@NotNull @Positive Long userId,
                             @Pattern(regexp = AuthDtos.USERNAME_PATTERN) String username,
                             @Email @Size(max = 254) String email,
                             @Pattern(regexp = "CUSTOMER|ADMIN") String role,
                             Boolean confirmRoleChange) {}

    @GetMapping("/getbyid")
    @Transactional(readOnly = true)
    public UserDetails lookup(@RequestParam(required = false) Long userId) {
        if (userId == null || userId < 1) throw invalid("User ID must be positive.");
        return UserDetails.from(users.findById(userId).orElseThrow(AdminUserController::missing));
    }

    @PatchMapping("/modify")
    @Transactional
    public UserDetails modify(@Valid @RequestBody ModifyUser request, Authentication authentication) {
        if (request.username() == null && request.email() == null && request.role() == null)
            throw invalid("Provide a username, email or role.");
        long actorId = Long.parseLong(authentication.getName());
        // All admin mutations acquire active administrator rows in the same order, before the target.
        var admins = users.lockActiveAdministrators();
        if (!(authentication.getCredentials() instanceof String accessId)
            || accessTokens.findActiveUser(accessId, actorId, Instant.now()).isEmpty())
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        if (admins.stream().noneMatch(admin -> admin.getId() == actorId))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied.");
        User target = users.findIdentityForUpdate(request.userId()).orElseThrow(AdminUserController::missing);
        String username = request.username() == null ? target.getUsername() : request.username().toLowerCase(Locale.ROOT);
        String email = request.email() == null ? target.getEmail() : request.email().toLowerCase(Locale.ROOT);
        String role = request.role() == null ? target.getRole() : request.role();

        boolean usernameChanged = !username.equals(target.getUsername());
        boolean emailChanged = !email.equals(target.getEmail());
        boolean roleChanged = !role.equals(target.getRole());
        if (usernameChanged && (username.length() < 6 || username.startsWith("legacy-")))
            throw invalid("Choose a username of at least six characters without the reserved legacy- prefix.");
        if (emailChanged && (email.isBlank() || !email.equals(email.strip())))
            throw invalid("Enter a valid email address without surrounding whitespace.");
        if (roleChanged && !Boolean.TRUE.equals(request.confirmRoleChange()))
            throw invalid("Confirm the role change.");
        if (roleChanged && target.isActive() && "ADMIN".equals(target.getRole()) && admins.size() == 1)
            throw conflict("The last active administrator cannot be demoted.");
        if (usernameChanged && users.findByUsernameIgnoreCase(username).filter(u -> !u.getId().equals(target.getId())).isPresent())
            throw conflict("Username is already registered.");
        if (emailChanged && users.findByEmailIgnoreCase(email).filter(u -> !u.getId().equals(target.getId())).isPresent())
            throw conflict("Email is already registered.");
        if (usernameChanged || emailChanged || roleChanged) {
            target.updateIdentity(username, email, role);
            try {
                users.flush();
            } catch (DataIntegrityViolationException ex) {
                throw conflict("Username or email is already registered.");
            }
            auth.revokeIdentityCredentials(target.getId());
        }
        return UserDetails.from(target);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found.");
    }
}
