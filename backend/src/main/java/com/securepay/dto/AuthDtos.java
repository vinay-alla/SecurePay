package com.securepay.dto;

import com.securepay.model.LoginHistory;
import com.securepay.model.TrustedDevice;
import com.securepay.model.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public final class AuthDtos {

    private AuthDtos() {
    }

    /** At least 8 characters with an uppercase letter, a lowercase letter, a digit and a symbol. */
    public static final String STRONG_PASSWORD = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,72}$";
    public static final String STRONG_PASSWORD_MESSAGE =
            "Use 8-72 characters with an uppercase letter, a lowercase letter, a number and a symbol";

    public record RegisterRequest(
            @NotBlank @Size(max = 120) String fullName,
            @NotBlank @Email @Size(max = 160) String email,
            @NotBlank @Pattern(regexp = STRONG_PASSWORD, message = STRONG_PASSWORD_MESSAGE) String password) {
    }

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {
    }

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Pattern(regexp = STRONG_PASSWORD, message = STRONG_PASSWORD_MESSAGE) String newPassword) {
    }

    public record UserDto(Long id, String fullName, String email, String role, Instant createdAt) {
        public static UserDto of(User u) {
            return new UserDto(u.getId(), u.getFullName(), u.getEmail(), u.getRole().name(), u.getCreatedAt());
        }
    }

    public record AuthResponse(String token, long expiresInSeconds, UserDto user, boolean newDevice) {
    }

    public record LoginHistoryDto(Instant at, boolean success, String ipAddress, String userAgent, String deviceId) {
        public static LoginHistoryDto of(LoginHistory h) {
            return new LoginHistoryDto(h.getCreatedAt(), h.isSuccess(), h.getIpAddress(), h.getUserAgent(), h.getDeviceId());
        }
    }

    public record DeviceDto(Long id, String deviceId, String label, boolean trusted, boolean current,
                            Instant firstSeenAt, Instant lastSeenAt) {
        public static DeviceDto of(TrustedDevice d, String currentDeviceId) {
            return new DeviceDto(d.getId(), d.getDeviceId(), d.getLabel(), d.isTrusted(),
                    d.getDeviceId().equals(currentDeviceId), d.getFirstSeenAt(), d.getLastSeenAt());
        }
    }

    /** Where a request came from. deviceId is a random id the browser keeps in localStorage. */
    public record ClientInfo(String ipAddress, String userAgent, String deviceId) {
    }
}
