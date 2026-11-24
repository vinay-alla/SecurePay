package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.dto.AuthDtos.*;
import com.securepay.dto.PageDto;
import com.securepay.exception.ApiException;
import com.securepay.model.Account;
import com.securepay.model.Alert;
import com.securepay.model.LoginHistory;
import com.securepay.model.User;
import com.securepay.repository.LoginHistoryRepository;
import com.securepay.repository.UserRepository;
import com.securepay.security.JwtService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

@Service
public class AuthService {

    private static final String BAD_CREDENTIALS = "Invalid email or password";

    private final UserRepository users;
    private final LoginHistoryRepository loginHistory;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AccountService accountService;
    private final DeviceService devices;
    private final AlertService alerts;
    private final AuditService audit;
    private final SecurePayProperties props;
    private final Clock clock;

    public AuthService(UserRepository users, LoginHistoryRepository loginHistory, PasswordEncoder encoder,
                       JwtService jwt, AccountService accountService, DeviceService devices, AlertService alerts,
                       AuditService audit, SecurePayProperties props, Clock clock) {
        this.users = users;
        this.loginHistory = loginHistory;
        this.encoder = encoder;
        this.jwt = jwt;
        this.accountService = accountService;
        this.devices = devices;
        this.alerts = alerts;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
    }

    @Transactional
    public AuthResponse register(RegisterRequest req, ClientInfo client) {
        String email = req.email().trim().toLowerCase();
        if (users.existsByEmailIgnoreCase(email)) {
            throw ApiException.conflict("An account with this email already exists");
        }
        Instant now = clock.instant();
        User user = users.save(new User(req.fullName().trim(), email, encoder.encode(req.password()),
                User.Role.CUSTOMER, now));
        accountService.open(user, Account.Type.SAVINGS);
        devices.recordSeen(user.getId(), client.deviceId(), client.userAgent(), true);
        loginHistory.save(new LoginHistory(user.getId(), true, client.ipAddress(), shorten(client.userAgent()),
                DeviceService.normalise(client.deviceId()), now));
        alerts.notify(user, "WELCOME", Alert.Severity.INFO,
                "Welcome to SecurePay! A savings account was opened for you. All money here is virtual.", null);
        audit.log(email, "USER_REGISTERED", "user:" + user.getId(), null);
        return new AuthResponse(jwt.issue(user), jwt.expirationSeconds(), UserDto.of(user), false);
    }

    /** Failed attempts are committed even though we throw (noRollbackFor), so lockout counting works. */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse login(LoginRequest req, ClientInfo client) {
        Instant now = clock.instant();
        User user = users.findByEmailIgnoreCase(req.email().trim())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, BAD_CREDENTIALS));
        String device = DeviceService.normalise(client.deviceId());

        if (user.getStatus() != User.Status.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "This user has been disabled. Contact support.");
        }
        if (user.isLocked(now)) {
            loginHistory.save(new LoginHistory(user.getId(), false, client.ipAddress(), shorten(client.userAgent()), device, now));
            long minutes = Math.max(1, Duration.between(now, user.getLockedUntil()).toMinutes() + 1);
            throw new ApiException(HttpStatus.LOCKED,
                    "Too many failed attempts. Sign-in is locked for about " + minutes + " more minute(s).");
        }
        if (!encoder.matches(req.password(), user.getPasswordHash())) {
            recordFailure(user, client, device, now);
            throw new ApiException(HttpStatus.UNAUTHORIZED, BAD_CREDENTIALS);
        }

        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        boolean newDevice = devices.recordSeen(user.getId(), device, client.userAgent(), false);
        loginHistory.save(new LoginHistory(user.getId(), true, client.ipAddress(), shorten(client.userAgent()), device, now));
        if (newDevice && user.getRole() == User.Role.CUSTOMER) {
            alerts.notify(user, "NEW_DEVICE_LOGIN", Alert.Severity.WARNING,
                    "A new device signed in to your account (" + summariseAgent(client.userAgent()) + ", IP "
                            + client.ipAddress() + "). If this was not you, change your password and freeze your accounts.", null);
        }
        audit.log(user.getEmail(), "LOGIN_SUCCESS", "user:" + user.getId(), newDevice ? "new device" : null);
        return new AuthResponse(jwt.issue(user), jwt.expirationSeconds(), UserDto.of(user), newDevice);
    }

    private void recordFailure(User user, ClientInfo client, String device, Instant now) {
        int attempts = user.getFailedLoginAttempts() + 1;
        loginHistory.save(new LoginHistory(user.getId(), false, client.ipAddress(), shorten(client.userAgent()), device, now));
        audit.log(user.getEmail(), "LOGIN_FAILED", "user:" + user.getId(), "attempt=" + attempts);
        int max = props.security().maxFailedLogins();
        if (attempts >= max) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(now.plus(Duration.ofMinutes(props.security().lockoutMinutes())));
            alerts.notify(user, "ACCOUNT_LOCKED", Alert.Severity.CRITICAL,
                    "Sign-in was locked for " + props.security().lockoutMinutes() + " minutes after " + max
                            + " failed password attempts.", null);
            audit.log("system", "USER_LOCKED", "user:" + user.getId(), "after " + max + " failed logins");
        } else {
            user.setFailedLoginAttempts(attempts);
            if (attempts == 3) {
                alerts.notify(user, "FAILED_LOGINS", Alert.Severity.WARNING,
                        "There were 3 unsuccessful sign-in attempts on your account.", null);
            }
        }
    }

    @Transactional
    public void changePassword(Long userId, ChangePasswordRequest req) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        if (!encoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw ApiException.badRequest("Current password is incorrect");
        }
        if (encoder.matches(req.newPassword(), user.getPasswordHash())) {
            throw ApiException.badRequest("The new password must be different");
        }
        user.setPasswordHash(encoder.encode(req.newPassword()));
        user.setPasswordChangedAt(clock.instant());
        alerts.notify(user, "PASSWORD_CHANGED", Alert.Severity.WARNING,
                "Your password was changed. Large transfers in the next 24 hours get extra checks.", null);
        audit.log(user.getEmail(), "PASSWORD_CHANGED", "user:" + userId, null);
    }

    @Transactional(readOnly = true)
    public UserDto me(Long userId) {
        return users.findById(userId).map(UserDto::of).orElseThrow(() -> ApiException.notFound("User not found"));
    }

    @Transactional(readOnly = true)
    public PageDto<LoginHistoryDto> loginHistory(Long userId, int page, int size) {
        return PageDto.of(loginHistory.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(page, Math.min(size, 100))),
                LoginHistoryDto::of);
    }

    private static String shorten(String s) {
        if (s == null) return null;
        return s.length() > 255 ? s.substring(0, 255) : s;
    }

    private static String summariseAgent(String ua) {
        if (ua == null) return "unknown browser";
        String browser = ua.contains("Edg/") ? "Edge" : ua.contains("Chrome/") ? "Chrome"
                : ua.contains("Firefox/") ? "Firefox" : ua.contains("Safari/") ? "Safari" : "browser";
        String os = ua.contains("Windows") ? "Windows" : ua.contains("Android") ? "Android"
                : ua.contains("iPhone") ? "iPhone" : ua.contains("Mac OS") ? "macOS" : ua.contains("Linux") ? "Linux" : "";
        return (browser + " " + os).trim();
    }
}
