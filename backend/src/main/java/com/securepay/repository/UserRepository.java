package com.securepay.repository;

import com.securepay.model.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    long countByRole(User.Role role);

    java.util.List<User> findByRoleOrderByFullNameAsc(User.Role role);

    Optional<User> findByPayIdIgnoreCase(String payId);

    Optional<User> findByPhoneHash(String phoneHash);

    boolean existsByPayIdIgnoreCase(String payId);

    java.util.List<User> findByPayIdIsNull();
}
