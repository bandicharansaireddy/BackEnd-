package com.freshmart.api.admin.bootstrap;

import com.freshmart.api.auth.AuthDtos.UsernameRegistration;
import jakarta.validation.Validator;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.Locale;

@Component
public class AdminBootstrap implements ApplicationRunner {
    private final JdbcTemplate database;
    private final PasswordEncoder passwords;
    private final Validator validator;
    private final Environment environment;

    public AdminBootstrap(JdbcTemplate database, PasswordEncoder passwords, Validator validator, Environment environment) {
        this.database = database;
        this.passwords = passwords;
        this.validator = validator;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!environment.getProperty("FRESHMART_ADMIN_BOOTSTRAP_ENABLED", Boolean.class, false)) return;

        database.execute((ConnectionCallback<Void>) connection -> {
            if (!connection.getAutoCommit()) {
                throw new IllegalStateException("Admin bootstrap requires an autocommit connection.");
            }
            if (!scalarBoolean(connection, "SELECT GET_LOCK(SHA2(CONCAT('freshmart-admin:',DATABASE()),256), 10)")) {
                throw new IllegalStateException("Could not acquire the admin bootstrap lock.");
            }
            try {
                if (!scalarBoolean(connection, "SELECT EXISTS(SELECT 1 FROM users WHERE role='ADMIN')")) {
                    createAdministrator(connection);
                }
                return null;
            } finally {
                try {
                    if (!scalarBoolean(connection, "SELECT RELEASE_LOCK(SHA2(CONCAT('freshmart-admin:',DATABASE()),256))")) {
                        throw new SQLException("Could not release the admin bootstrap lock.");
                    }
                } catch (SQLException e) {
                    connection.abort(Runnable::run);
                    throw e;
                }
            }
        });
    }

    private void createAdministrator(Connection connection) throws SQLException {
        String username = environment.getProperty("FRESHMART_ADMIN_USERNAME", "").trim();
        String email = environment.getProperty("FRESHMART_ADMIN_EMAIL", "").trim().toLowerCase(Locale.ROOT);
        String password = environment.getProperty("FRESHMART_ADMIN_PASSWORD", "");
        var input = new UsernameRegistration(username, email, password, "Administrator", null);
        if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72 ||
                !validator.validate(input).isEmpty()) {
            throw new IllegalStateException("Admin bootstrap configuration is missing or invalid.");
        }
        try (var lookup = connection.prepareStatement(
                "SELECT 1 FROM users WHERE LOWER(username)=LOWER(?) OR LOWER(email)=LOWER(?) LIMIT 1")) {
            lookup.setString(1, username);
            lookup.setString(2, email);
            try (var result = lookup.executeQuery()) {
                if (result.next()) throw new IllegalStateException("Admin bootstrap identity is already in use.");
            }
        }
        try (var insert = connection.prepareStatement("""
                INSERT INTO users(username, full_name, email, password_hash, role)
                VALUES (?, 'Administrator', ?, ?, 'ADMIN')
                """)) {
            insert.setString(1, username);
            insert.setString(2, email);
            insert.setString(3, passwords.encode(password));
            insert.executeUpdate();
        } catch (SQLIntegrityConstraintViolationException e) {
            throw new IllegalStateException("Admin bootstrap identity is already in use.");
        }
    }

    private static boolean scalarBoolean(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            return result.next() && result.getBoolean(1);
        }
    }
}
