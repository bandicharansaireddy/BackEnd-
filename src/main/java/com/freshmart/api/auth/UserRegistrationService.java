package com.freshmart.api.auth;

import com.freshmart.api.user.User;
import com.freshmart.api.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Service
public class UserRegistrationService {
    private final UserRepository users;
    private final PasswordEncoder passwords;

    public UserRegistrationService(UserRepository users, PasswordEncoder passwords) {
        this.users = users;
        this.passwords = passwords;
    }

    @Transactional
    public AuthDtos.UserIdentity register(AuthDtos.UsernameRegistration request) {
        String username = request.username().toLowerCase(Locale.ROOT);
        String email = request.email().toLowerCase(Locale.ROOT);
        if (username.startsWith("legacy-")) throw invalid("Choose a different username");
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72)
            throw invalid("Password must be at most 72 UTF-8 bytes");
        if (users.existsByUsernameIgnoreCase(username)) throw invalid("Username is already registered");
        if (users.existsByEmailIgnoreCase(email)) throw invalid("Email is already registered");
        if (request.mobile() != null && users.existsByMobile(request.mobile()))
            throw invalid("Mobile number is already registered");
        String name = request.fullName() == null ? username : request.fullName().trim();
        if (name.isEmpty()) throw invalid("Full name cannot be empty");
        try {
            User user = users.saveAndFlush(new User(username, name, email, request.mobile(),
                passwords.encode(request.password())));
            return AuthDtos.UserIdentity.from(user);
        } catch (DataIntegrityViolationException e) {
            throw invalid("Username, email or mobile number is already registered");
        }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
