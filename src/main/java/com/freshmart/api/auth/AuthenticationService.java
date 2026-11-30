package com.freshmart.api.auth;

import com.freshmart.api.user.User;
import com.freshmart.api.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthenticationService {
    private static final String DUMMY_HASH = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";
    private final UserRepository users;
    private final PasswordEncoder passwords;

    public AuthenticationService(UserRepository users, PasswordEncoder passwords) {
        this.users = users;
        this.passwords = passwords;
    }

    public User authenticate(AuthDtos.LoginRequest request) {
        String identifier = (request.cookieOnly() ? request.username() : request.identifier()).trim();
        var match = request.adminLogin() ? users.findFirstByUsernameIgnoreCase(identifier)
            : request.cookieOnly()
            ? users.findFirstByUsernameIgnoreCase(identifier).or(() -> users.findFirstByEmailIgnoreCaseOrMobile(identifier, identifier))
            : users.findFirstByEmailIgnoreCaseOrMobile(identifier, identifier);
        User user = match.orElse(null);
        boolean matches = passwords.matches(request.password(), user == null ? DUMMY_HASH : user.getPasswordHash());
        if (!matches || user == null || !user.isActive()) {
            String message = request.cookieOnly() ? "Invalid username or password" : "Invalid email/mobile or password";
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, message);
        }
        return user;
    }
}
