package com.securepay.service;

import com.securepay.dto.AuthDtos.DeviceDto;
import com.securepay.exception.ApiException;
import com.securepay.model.TrustedDevice;
import com.securepay.repository.TrustedDeviceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Device recognition. A device becomes trusted when the user registers on it, completes an OTP check on it,
 * or marks it trusted in security settings.
 */
@Service
public class DeviceService {

    public static final String UNKNOWN = "unknown";

    private final TrustedDeviceRepository repo;
    private final Clock clock;

    public DeviceService(TrustedDeviceRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    public static String normalise(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) return UNKNOWN;
        String trimmed = deviceId.trim();
        return trimmed.length() > 100 ? trimmed.substring(0, 100) : trimmed;
    }

    /** Records a sign-in. Returns true when this device has never been seen for this user. */
    public boolean recordSeen(Long userId, String deviceId, String label, boolean trust) {
        Instant now = clock.instant();
        String id = normalise(deviceId);
        var existing = repo.findByUserIdAndDeviceId(userId, id);
        if (existing.isPresent()) {
            TrustedDevice d = existing.get();
            d.setLastSeenAt(now);
            if (trust) d.setTrusted(true);
            return false;
        }
        repo.save(new TrustedDevice(userId, id, shorten(label), trust && !UNKNOWN.equals(id), now));
        return true;
    }

    public boolean isTrusted(Long userId, String deviceId) {
        String id = normalise(deviceId);
        if (UNKNOWN.equals(id)) return false;
        return repo.findByUserIdAndDeviceId(userId, id).map(TrustedDevice::isTrusted).orElse(false);
    }

    public void trust(Long userId, String deviceId) {
        String id = normalise(deviceId);
        if (UNKNOWN.equals(id)) return;
        repo.findByUserIdAndDeviceId(userId, id).ifPresentOrElse(
                d -> d.setTrusted(true),
                () -> repo.save(new TrustedDevice(userId, id, null, true, clock.instant())));
    }

    @Transactional(readOnly = true)
    public List<DeviceDto> list(Long userId, String currentDeviceId) {
        String current = normalise(currentDeviceId);
        return repo.findByUserIdOrderByLastSeenAtDesc(userId).stream().map(d -> DeviceDto.of(d, current)).toList();
    }

    @Transactional
    public void setTrusted(Long userId, Long deviceRowId, boolean trusted) {
        TrustedDevice d = repo.findById(deviceRowId)
                .filter(x -> x.getUserId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Device not found"));
        d.setTrusted(trusted);
    }

    private static String shorten(String s) {
        if (s == null) return null;
        return s.length() > 255 ? s.substring(0, 255) : s;
    }
}
