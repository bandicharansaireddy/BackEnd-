package com.freshmart.api.auth;

import com.freshmart.api.user.User;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "tokens")
public class AccessToken {
    @Id @Column(length = 36)
    private String id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "refresh_session_id", nullable = false, unique = true)
    private RefreshSession refreshSession;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected AccessToken() { }

    AccessToken(String id, RefreshSession refreshSession, User user, Instant expiresAt) {
        this.id = id;
        this.refreshSession = refreshSession;
        this.user = user;
        this.expiresAt = expiresAt;
    }
}
