package com.securepay.dto;

import com.securepay.model.UserSession;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.securepay.model.LoginHistory;
import com.securepay.model.TrustedDevice;
import com.securepay.model.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
                          boolean emailVerified, boolean twoFactorEnabled, Instant createdAt, String payId, boolean pinSet,
                          boolean totpEnabled) {
        public static UserDto of(User u) {
            return new UserDto(u.getId(), u.getFullName(), u.getEmail(), u.getRole().name(), u.getPhone(),
                    u.getPreferredLanguage(), u.isEmailVerified(), u.isTwoFactorEnabled(), u.getCreatedAt(),
                    u.getPayId(), u.hasPin(), u.isTotpEnabled());
        }
    }

    /**
     * Either a session (token + user) or, when 2FA is on, a challenge to complete with POST /auth/login/verify.
     * demoCode carries the code when it could not be emailed (demo mode only). twoFactorMethod is EMAIL or TOTP
     * (authenticator app).
     */
    public record AuthResponse(String token, long expiresInSeconds, UserDto user, boolean newDevice,
                               boolean twoFactorRequired, String challenge, String demoCode, String twoFactorMethod,
                               @JsonIgnore String refreshToken) {
        public static AuthResponse session(String token, long expires, UserDto user, boolean newDevice,
                                           String challenge, String demoCode, String refreshToken) {
            return new AuthResponse(token, expires, user, newDevice, false, challenge, demoCode, null, refreshToken);
        }

        public static AuthResponse twoFactor(String challenge, String demoCode, String method) {
            return new AuthResponse(null, 0, null, false, true, challenge, demoCode, method, null);
        }
    }

    /**
     * A signed-in browser. ipAddress is the last one it used (hidden on the public demo). current marks the browser
     * asking.
     */
    public record SessionDto(Long id, String device, String userAgent, String ipAddress, Instant createdAt,
                             Instant lastUsedAt, boolean current) {
        public static SessionDto of(UserSession s, Long currentId) {
            return new SessionDto(s.getId(), s.getDeviceId(), s.getUserAgent(), s.getIpAddress(), s.getCreatedAt(),
                    s.getLastUsedAt(), s.getId().equals(currentId));
        }
    }

    /** code is the 6-digit code or, for sign-in with an authenticator app, a recovery code such as abcde-fghij. */
    public record VerifyCodeRequest(@NotBlank @Size(max = 64) String challenge,
                                    @NotBlank @Pattern(regexp = "\\s*(\\d{6}|[a-zA-Z0-9]{5}-?[a-zA-Z0-9]{5})\\s*",
                                            message = "Enter the 6-digit code") String code) {
    }

    public record TotpSetupResponse(String secret, String otpauthUri) {
    }

    public record TotpStatusResponse(boolean enabled, int recoveryCodesLeft) {
    }

    public record TotpCodeRequest(@NotBlank @Pattern(regexp = "\\s*\\d{6}\\s*", message = "Enter the 6-digit code") String code) {
    }

    public record TotpDisableRequest(@NotBlank String password, @NotBlank @Size(max = 20) String code) {
    }

    public record RecoveryCodesResponse(java.util.List<String> recoveryCodes) {
    }

    public record PasskeyDto(Long id, String label, Instant createdAt, Instant lastUsedAt) {
        public static PasskeyDto of(com.securepay.model.Passkey k) {
            return new PasskeyDto(k.getId(), k.getLabel(), k.getCreatedAt(), k.getLastUsedAt());
        }
    }

    /** publicKey is what the browser's navigator.credentials call takes; ceremony is sent back with its answer. */
    public record PasskeyOptions(String ceremony, JsonNode publicKey) {
    }

    public record AddPasskeyRequest(@NotBlank String password) {
    }

    public record NewPasskeyRequest(@NotBlank @Size(max = 64) String ceremony, @Size(max = 60) String label,
                                    @NotNull JsonNode credential) {
    }

    public record PasskeyLoginRequest(@NotBlank @Size(max = 64) String ceremony, @NotNull JsonNode credential) {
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
