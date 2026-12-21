package com.securepay.repository;

import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import com.securepay.model.VerificationCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Modifying;

import java.util.Optional;

public interface VerificationCodeRepository extends JpaRepository<VerificationCode, Long> {
    Optional<VerificationCode> findByChallenge(String challenge);

    /** Locked, so parallel guesses at one code are counted one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from VerificationCode v where v.challenge = :challenge")
    Optional<VerificationCode> findForUpdate(@Param("challenge") String challenge);

    @Modifying
    @Query("update VerificationCode v set v.used = true where v.user.id = :userId and v.purpose = :purpose and v.used = false")
    int invalidateAll(@Param("userId") Long userId, @Param("purpose") VerificationCode.Purpose purpose);
}
