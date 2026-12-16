package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.dto.AuthDtos.*;
import com.securepay.dto.PageDto;
import com.securepay.exception.ApiException;
import com.securepay.model.Account;
import com.securepay.model.Alert;
import com.securepay.model.LoginHistory;
import com.securepay.model.User;
import com.securepay.model.VerificationCode.Purpose;
import com.securepay.repository.LoginHistoryRepository;
import com.securepay.repository.UserRepository;
import com.securepay.security.JwtService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

@Service
public class AuthService {

    private static final String BAD_CREDENTIALS = "Invalid email or password";
    private static final Duration LOGIN_CODE_TTL = Duration.ofMinutes(5);
    private static final Duration RESET_CODE_TTL = Duration.ofMinutes(15);
    private static final Duration EMAIL_CODE_TTL = Duration.ofHours(24);

    private final UserRepository users;
    private final LoginHistoryRepository loginHistory;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AccountService accountService;
    private final DeviceService devices;
    private final AlertService alerts;
    private final AuditService audit;
    private final CodeService codes;
    private final SecurePayProperties props;
    private final Clock clock;
    private final PayService payIds;
    private final MailService mail;
    private final TotpService totp;
    private final com.securepay.config.DemoAccounts demoAccounts;

    public AuthService(UserRepository users, LoginHistoryRepository loginHistory, PasswordEncoder encoder,
                       JwtService jwt, AccountService accountService, DeviceService devices, AlertService alerts,
                       AuditService audit, CodeService codes, SecurePayProperties props, Clock clock, PayService payIds,
                       MailService mail, TotpService totp, com.securepay.config.DemoAccounts demoAccounts) {
        this.demoAccounts = demoAccounts;
        this.payIds = payIds;
        this.mail = mail;
        this.totp = totp;
        this.users = users;
        this.loginHistory = loginHistory;
        this.encoder = encoder;
        this.jwt = jwt;
        this.accountService = accountService;
        this.devices = devices;
        this.alerts = alerts;
        this.audit = audit;
        this.codes = codes;
        this.props = props;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ registration and email

    @Transactional
    public AuthResponse register(RegisterRequest req, ClientInfo client) {
        String email = req.email().trim().toLowerCase();
        if (users.existsByEmailIgnoreCase(email)) {
            throw ApiException.conflict("An account with this email already exists");
        }
        Instant now = clock.instant();
        User user = users.save(new User(req.fullName().trim(), email, encoder.encode(req.password()),
                User.Role.CUSTOMER, now));
        payIds.assignPayId(user);
        accountService.open(user, Account.Type.SAVINGS);
        devices.recordSeen(user.getId(), client.deviceId(), client.userAgent(), true);
        loginHistory.save(new LoginHistory(user.getId(), true, demoAccounts.visibleIp(client.ipAddress()), shorten(client.userAgent()),
                DeviceService.normalise(client.deviceId()), now));
        CodeService.Issued emailCode = codes.issue(user, Purpose.EMAIL_VERIFY, EMAIL_CODE_TTL);
        String shown = mail.deliverCode(user, "verify your email", emailCode.code(), EMAIL_CODE_TTL);
        alerts.notify(user, "WELCOME", Alert.Severity.INFO,
                "Welcome to SecurePay! A savings account was opened for you. All money here is virtual. "
                        + "We sent a verification code to " + email + ".", null);
        audit.log(email, "USER_REGISTERED", "user:" + user.getId(), null);
        return AuthResponse.session(jwt.issue(user), jwt.expirationSeconds(), UserDto.of(user), false,
                emailCode.challenge(), shown);
    }

    @Transactional
    public ChallengeResponse resendEmailVerification(Long userId) {
        User user = user(userId);
        if (user.isEmailVerified()) throw ApiException.badRequest("Your email is already verified");
        CodeService.Issued issued = codes.issue(user, Purpose.EMAIL_VERIFY, EMAIL_CODE_TTL);
        String shown = mail.deliverCode(user, "verify your email", issued.code(), EMAIL_CODE_TTL);
        return new ChallengeResponse(issued.challenge(), shown, sentMessage(shown, user.getEmail(), "a new code"));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public UserDto verifyEmail(Long userId, VerifyCodeRequest req) {
        User user = codes.verify(req.challenge(), req.code(), Purpose.EMAIL_VERIFY);
        if (!user.getId().equals(userId)) throw ApiException.badRequest("This code belongs to another user");
        user.setEmailVerified(true);
        audit.log(user.getEmail(), "EMAIL_VERIFIED", "user:" + userId, null);
        return UserDto.of(user);
    }

    // ------------------------------------------------------------------ sign-in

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
            loginHistory.save(new LoginHistory(user.getId(), false, demoAccounts.visibleIp(client.ipAddress()), shorten(client.userAgent()), device, now));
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

        if (user.isTotpEnabled()) {
            // The challenge ties the second step to this password check; the code itself comes from the app.
            CodeService.Issued issued = codes.issue(user, Purpose.LOGIN_2FA, LOGIN_CODE_TTL);
            audit.log(user.getEmail(), "LOGIN_2FA_CHALLENGE", "user:" + user.getId(), "totp");
            return AuthResponse.twoFactor(issued.challenge(), null, "TOTP");
        }
        if (user.isTwoFactorEnabled()) {
            CodeService.Issued issued = codes.issue(user, Purpose.LOGIN_2FA, LOGIN_CODE_TTL);
            audit.log(user.getEmail(), "LOGIN_2FA_CHALLENGE", "user:" + user.getId(), null);
            return AuthResponse.twoFactor(issued.challenge(),
                    mail.deliverCode(user, "sign in", issued.code(), LOGIN_CODE_TTL), "EMAIL");
        }
        return completeLogin(user, client, now);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse verifyLogin(VerifyCodeRequest req, ClientInfo client) {
        User user = codes.verify(req.challenge(), Purpose.LOGIN_2FA, (vc, u) -> u.isTotpEnabled()
                ? totp.verify(u, req.code())
                : MessageDigest.isEqual(vc.getCodeHash().getBytes(StandardCharsets.UTF_8),
                        CodeService.hash(req.challenge(), req.code().trim()).getBytes(StandardCharsets.UTF_8)));
        if (user.getStatus() != User.Status.ACTIVE || user.isLocked(clock.instant())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Sign-in is not allowed for this user right now");
        }
        return completeLogin(user, client, clock.instant());
    }

    private AuthResponse completeLogin(User user, ClientInfo client, Instant now) {
        String device = DeviceService.normalise(client.deviceId());
        boolean newDevice = devices.recordSeen(user.getId(), device, client.userAgent(), false);
        loginHistory.save(new LoginHistory(user.getId(), true, demoAccounts.visibleIp(client.ipAddress()), shorten(client.userAgent()), device, now));
        // On the shared demo login every visitor is a "new device"; warning the others about each one is just noise.
        if (newDevice && user.getRole() == User.Role.CUSTOMER && !demoAccounts.isShared(user)) {
            alerts.notify(user, "NEW_DEVICE_LOGIN", Alert.Severity.WARNING,
                    "A new device signed in to your account (" + summariseAgent(client.userAgent()) + ", IP "
                            + demoAccounts.visibleIp(client.ipAddress()) + "). If this was not you, change your password and freeze your accounts.", null);
        }
        audit.log(user.getEmail(), "LOGIN_SUCCESS", "user:" + user.getId(), newDevice ? "new device" : null);
        return AuthResponse.session(jwt.issue(user), jwt.expirationSeconds(), UserDto.of(user), newDevice, null, null);
    }

    private void recordFailure(User user, ClientInfo client, String device, Instant now) {
        int attempts = user.getFailedLoginAttempts() + 1;
        loginHistory.save(new LoginHistory(user.getId(), false, demoAccounts.visibleIp(client.ipAddress()), shorten(client.userAgent()), device, now));
        audit.log(user.getEmail(), "LOGIN_FAILED", "user:" + user.getId(), "attempt=" + attempts);
        int max = props.security().maxFailedLogins();
        if (demoAccounts.isShared(user)) return; // shared public-demo login: a stranger must not lock it for everyone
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

    // ------------------------------------------------------------------ passwords and sessions

    /**
     * Always answers the same way, whether or not the email exists, so it cannot be used to find customers.
     * (In demo mode the simulated code is included, which does reveal it; demo mode is for local use only.)
     */
    @Transactional
    public ChallengeResponse forgotPassword(ForgotPasswordRequest req) {
        String message = "If an account exists for that email, we sent a reset code. It is valid for 15 minutes.";
        // In demo mode without mail, the code is shown on screen, which does reveal whether the account exists.
        return users.findByEmailIgnoreCase(req.email().trim())
                .filter(u -> u.getStatus() == User.Status.ACTIVE)
                .map(u -> {
                    CodeService.Issued issued = codes.issue(u, Purpose.PASSWORD_RESET, RESET_CODE_TTL);
                    audit.log(u.getEmail(), "PASSWORD_RESET_REQUESTED", "user:" + u.getId(), null);
                    return new ChallengeResponse(issued.challenge(),
                            mail.deliverCode(u, "reset your password", issued.code(), RESET_CODE_TTL), message);
                })
                .orElseGet(() -> new ChallengeResponse(codes.decoyChallenge(), null, message));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public void resetPassword(ResetPasswordRequest req) {
        User user = codes.verify(req.challenge(), req.code(), Purpose.PASSWORD_RESET);
        demoAccounts.guard(user, "reset the password");
        Instant now = clock.instant();
        user.setPasswordHash(encoder.encode(req.newPassword()));
        user.setPasswordChangedAt(now);
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        user.revokeTokens();
        alerts.notify(user, "PASSWORD_RESET", Alert.Severity.CRITICAL,
                "Your password was reset and all other sessions were signed out. If this was not you, contact support now.", null);
        audit.log(user.getEmail(), "PASSWORD_RESET", "user:" + user.getId(), "all sessions revoked");
    }

    /** Returns a fresh token because changing the password signs out every existing session. */
    @Transactional
    public AuthResponse changePassword(Long userId, ChangePasswordRequest req) {
        User user = user(userId);
        demoAccounts.guard(user, "change the password");
        if (!encoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw ApiException.badRequest("Current password is incorrect");
        }
        if (encoder.matches(req.newPassword(), user.getPasswordHash())) {
            throw ApiException.badRequest("The new password must be different");
        }
        user.setPasswordHash(encoder.encode(req.newPassword()));
        user.setPasswordChangedAt(clock.instant());
        user.revokeTokens();
        alerts.notify(user, "PASSWORD_CHANGED", Alert.Severity.WARNING,
                "Your password was changed and other sessions were signed out. Large transfers in the next 24 hours get extra checks.", null);
        audit.log(user.getEmail(), "PASSWORD_CHANGED", "user:" + userId, "all sessions revoked");
        return AuthResponse.session(jwt.issue(user), jwt.expirationSeconds(), UserDto.of(user), false, null, null);
    }

    @Transactional
    public void logoutEverywhere(Long userId) {
        User user = user(userId);
        demoAccounts.guard(user, "sign out every device");
        user.revokeTokens();
        audit.log(user.getEmail(), "LOGOUT_ALL", "user:" + userId, null);
    }

    @Transactional
    public UserDto updateProfile(Long userId, UpdateProfileRequest req) {
        User user = user(userId);
        StringBuilder changes = new StringBuilder();
        if (req.fullName() != null && !req.fullName().isBlank()) {
            user.setFullName(req.fullName().trim());
            changes.append("name ");
        }
        if (req.phone() != null) {
            // Stored as 10 digits so people can pay "by phone number" whatever format was typed.
            String digits = req.phone().replaceAll("[^0-9]", "");
            if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
            if (!digits.isEmpty() && digits.length() != 10) throw ApiException.badRequest("Enter a 10-digit mobile number");
            String phone = digits.isEmpty() ? null : digits;
            if (phone != null && users.findByPhone(phone).filter(o -> !o.getId().equals(userId)).isPresent()) {
                throw ApiException.conflict("This mobile number is already linked to another SecurePay account");
            }
            user.setPhone(phone);
            changes.append("phone ");
        }
        if (req.preferredLanguage() != null) {
            user.setPreferredLanguage(req.preferredLanguage());
            changes.append("language ");
        }
        if (req.twoFactorEnabled() != null && req.twoFactorEnabled() != user.isTwoFactorEnabled()) {
            demoAccounts.guard(user, "change two-step sign-in");
            user.setTwoFactorEnabled(req.twoFactorEnabled());
            changes.append(req.twoFactorEnabled() ? "2fa-on " : "2fa-off ");
            alerts.notify(user, req.twoFactorEnabled() ? "2FA_ENABLED" : "2FA_DISABLED",
                    req.twoFactorEnabled() ? Alert.Severity.INFO : Alert.Severity.WARNING,
                    req.twoFactorEnabled() ? "Two-step sign-in is now on. You will need a one-time code at every sign-in."
                            : "Two-step sign-in was turned off. If this was not you, change your password.", null);
        }
        audit.log(user.getEmail(), "PROFILE_UPDATED", "user:" + userId, changes.toString().trim());
        return UserDto.of(user);
    }

    @Transactional(readOnly = true)
    public UserDto me(Long userId) {
        return UserDto.of(user(userId));
    }

    @Transactional(readOnly = true)
    public PageDto<LoginHistoryDto> loginHistory(Long userId, int page, int size) {
        return PageDto.of(loginHistory.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(page, Math.min(size, 100))),
                LoginHistoryDto::of);
    }

    private User user(Long userId) {
        return users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private static String sentMessage(String shownCode, String email, String what) {
        return shownCode != null ? "Email is not set up on this server, so " + what + " is shown on screen."
                : "We emailed " + what + " to " + email + ".";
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
