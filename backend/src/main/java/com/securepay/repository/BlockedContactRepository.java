package com.securepay.repository;

import com.securepay.model.BlockedContact;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BlockedContactRepository extends JpaRepository<BlockedContact, Long> {

    boolean existsByUserIdAndBlockedUserId(Long userId, Long blockedUserId);

    Optional<BlockedContact> findByUserIdAndBlockedUserId(Long userId, Long blockedUserId);

    List<BlockedContact> findByUserIdOrderByCreatedAtDesc(Long userId);
}
