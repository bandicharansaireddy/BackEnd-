package com.freshmart.api.auth;

import com.freshmart.api.user.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface AccessTokenRepository extends JpaRepository<AccessToken, String> {
    @Query("""
        select u from AccessToken t join t.user u join t.refreshSession s
        where t.id = :id and u.id = :userId and u.active = true
          and t.expiresAt > :now and s.revokedAt is null and s.expiresAt > :now
        """)
    Optional<User> findActiveUser(@Param("id") String id, @Param("userId") Long userId,
                                  @Param("now") Instant now);

    @Modifying
    @Query("delete from AccessToken t where t.refreshSession.id = :id")
    void deleteForRefreshSession(@Param("id") String id);

    @Modifying
    @Query("delete from AccessToken t where t.user.id = :id")
    void deleteForUser(@Param("id") Long id);
}
