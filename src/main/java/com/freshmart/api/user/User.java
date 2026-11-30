package com.freshmart.api.user;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "users")
public class User {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 40)
    private String username;
    @Column(name = "full_name", nullable = false, length = 100)
    private String fullName;
    @Column(nullable = false, unique = true, length = 254)
    private String email;
    @Column(unique = true, length = 10)
    private String mobile;
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;
    @Column(nullable = false, length = 20)
    private String role = "CUSTOMER";
    @Column(nullable = false)
    private boolean active = true;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false, nullable = false)
    private Instant updatedAt;

    protected User() { }
    public User(String fullName, String email, String mobile, String passwordHash) {
        this("legacy-" + java.util.UUID.randomUUID().toString().replace("-", ""), fullName, email, mobile, passwordHash);
    }
    public User(String username, String fullName, String email, String mobile, String passwordHash) {
        this.username = username;
        this.fullName = fullName; this.email = email; this.mobile = mobile; this.passwordHash = passwordHash;
    }
    @PrePersist void onCreate() { if (createdAt == null) createdAt = Instant.now(); }
    public String getUsername() { return username; }
    public Long getId() { return id; }
    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getMobile() { return mobile; }
    public String getPasswordHash() { return passwordHash; }
    public String getRole() { return role; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public void updateIdentity(String username, String email, String role) {
        this.username = username;
        this.email = email;
        this.role = role;
    }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
}
