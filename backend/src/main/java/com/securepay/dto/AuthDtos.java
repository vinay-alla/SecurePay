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

    public record UserDto(Long id, String fullName, String email, String role, String phone, String preferredLanguage,
                          boolean emailVerified, boolean twoFactorEnabled, Instant createdAt, String payId, boolean pinSet) {
        public static UserDto of(User u) {
            return new UserDto(u.getId(), u.getFullName(), u.getEmail(), u.getRole().name(), u.getPhone(),
                    u.getPreferredLanguage(), u.isEmailVerified(), u.isTwoFactorEnabled(), u.getCreatedAt(),
                    u.getPayId(), u.hasPin());
        }
    }

    /**
     * Either a session (token + user) or, when 2FA is on, a challenge to complete with POST /auth/login/verify.
     * demoCode carries the simulated email/SMS code, and is only filled in demo mode.
     */
    public record AuthResponse(String token, long expiresInSeconds, UserDto user, boolean newDevice,
                               boolean twoFactorRequired, String challenge, String demoCode) {
        public static AuthResponse session(String token, long expires, UserDto user, boolean newDevice,
                                           String challenge, String demoCode) {
            return new AuthResponse(token, expires, user, newDevice, false, challenge, demoCode);
        }

        public static AuthResponse twoFactor(String challenge, String demoCode) {
            return new AuthResponse(null, 0, null, false, true, challenge, demoCode);
        }
    }

    public record VerifyCodeRequest(@NotBlank @Size(max = 64) String challenge,
                                    @NotBlank @Pattern(regexp = "\\d{6}", message = "Enter the 6-digit code") String code) {
    }

    public record ForgotPasswordRequest(@NotBlank @Email String email) {
    }

    public record ResetPasswordRequest(
            @NotBlank @Size(max = 64) String challenge,
            @NotBlank @Pattern(regexp = "\\d{6}", message = "Enter the 6-digit code") String code,
            @NotBlank @Pattern(regexp = STRONG_PASSWORD, message = STRONG_PASSWORD_MESSAGE) String newPassword) {
    }

    /** A challenge to complete with a code, plus the simulated code in demo mode. */
    public record ChallengeResponse(String challenge, String demoCode, String message) {
    }

    public record UpdateProfileRequest(
            @Size(min = 1, max = 120) String fullName,
            @Pattern(regexp = "^$|^\\+?[0-9 ]{7,20}$", message = "Enter a valid phone number") String phone,
            @Pattern(regexp = "en|te|hi", message = "Language must be en, te or hi") String preferredLanguage,
            Boolean twoFactorEnabled) {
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
