package com.securepay.repository;

import com.securepay.model.TrustedDevice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TrustedDeviceRepository extends JpaRepository<TrustedDevice, Long> {
    Optional<TrustedDevice> findByUserIdAndDeviceId(Long userId, String deviceId);

    List<TrustedDevice> findByUserIdOrderByLastSeenAtDesc(Long userId);
}
