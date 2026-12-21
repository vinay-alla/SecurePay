package com.securepay.repository;

import com.securepay.model.UserSession;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserSessionRepository extends JpaRepository<UserSession, Long> {

    /** Locked, so two refreshes with the same token are handled one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from UserSession s where s.selector = :selector")
    Optional<UserSession> findForUpdate(@Param("selector") String selector);

    @Query("""
            select s from UserSession s where s.userId = :userId and s.revokedAt is null and s.expiresAt > :now
            order by s.lastUsedAt desc, s.id desc
            """)
    List<UserSession> findActive(@Param("userId") Long userId, @Param("now") Instant now);

    @Modifying
    @Query("delete from UserSession s where s.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") Instant before);
}
