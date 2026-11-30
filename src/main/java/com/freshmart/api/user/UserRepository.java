package com.freshmart.api.user;

import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    boolean existsByUsernameIgnoreCase(String username);
    Optional<User> findByUsernameIgnoreCase(String username);
    Optional<User> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
    boolean existsByMobile(String mobile);
    Optional<User> findByEmailIgnoreCaseOrMobile(String email, String mobile);
    Optional<User> findByIdAndActiveTrue(Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id and u.active = true")
    Optional<User> findActiveForCartWrite(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findIdentityForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.active = true and u.role = 'ADMIN' order by u.id")
    java.util.List<User> lockActiveAdministrators();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findFirstByUsernameIgnoreCase(String username);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findFirstByEmailIgnoreCaseOrMobile(String email, String mobile);

    long countByActiveTrue();
}
