package com.securepay.repository;

import com.securepay.model.VerificationCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;

import java.util.Optional;

public interface VerificationCodeRepository extends JpaRepository<VerificationCode, Long> {
    Optional<VerificationCode> findByChallenge(String challenge);

    @Modifying
    @Query("update VerificationCode v set v.used = true where v.user.id = :userId and v.purpose = :purpose and v.used = false")
    int invalidateAll(@Param("userId") Long userId, @Param("purpose") VerificationCode.Purpose purpose);
}
