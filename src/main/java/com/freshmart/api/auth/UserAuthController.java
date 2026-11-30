package com.freshmart.api.auth;

import com.freshmart.api.user.UserRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/users")
public class UserAuthController {
    private final UserRegistrationService registration;
    private final UserRepository users;

    public UserAuthController(UserRegistrationService registration, UserRepository users) {
        this.registration = registration;
        this.users = users;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthDtos.UserIdentity register(@Valid @RequestBody AuthDtos.UsernameRegistration request) {
        return registration.register(request);
    }

    @GetMapping("/me")
    public AuthDtos.UserIdentity me(Authentication authentication) {
        return users.findByIdAndActiveTrue(Long.valueOf(authentication.getName()))
            .map(AuthDtos.UserIdentity::from)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
    }
}
