package com.securepay.service;

import com.securepay.security.FieldCipher;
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
    private final PasswordGuard guard;
    private final SessionService sessions;
    private final FieldCipher cipher;
    /** One answer for a wrong password, an unknown email and a locked account, with the lock rule spelled out for all. */
    private final String badCredentials;

    public AuthService(UserRepository users, LoginHistoryRepository loginHistory, PasswordEncoder encoder,
                       JwtService jwt, AccountService accountService, DeviceService devices, AlertService alerts,
                       AuditService audit, CodeService codes, SecurePayProperties props, Clock clock, PayService payIds,
                       MailService mail, TotpService totp, com.securepay.config.DemoAccounts demoAccounts,
                       PasswordGuard guard, SessionService sessions, FieldCipher cipher) {
        this.guard = guard;
        this.sessions = sessions;
        this.cipher = cipher;
        this.badCredentials = "Invalid email or password. After " + props.security().maxFailedLogins()
                + " wrong tries, sign-in pauses for " + props.security().lockoutMinutes() + " minutes.";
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
        return signIn(user, client, false, emailCode.challenge(), shown);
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

    /**
     * Failed attempts are committed even though we throw (noRollbackFor), so lockout counting works. Unknown emails
     * take as long as known ones, a locked account answers like an unknown one (its owner gets an alert), and
     * "disabled" is only said after the right password, so neither response nor timing tells a stranger which emails
     * have an account.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse login(LoginRequest req, ClientInfo client) {
        Instant now = clock.instant();
        String device = DeviceService.normalise(client.deviceId());
        User user = users.findByEmailIgnoreCase(req.email().trim()).orElse(null);
        if (user == null) {
            guard.pretendToCheck(req.password());
            audit.log(req.email().trim().toLowerCase(), "LOGIN_FAILED_UNKNOWN_EMAIL", null, null);
            throw new ApiException(HttpStatus.UNAUTHORIZED, badCredentials);
        }
        boolean ok;
        try {
            ok = guard.matches(user, req.password(), PasswordGuard.LOGIN_FAILED);
        } catch (ApiException locked) {
            loginHistory.save(new LoginHistory(user.getId(), false, demoAccounts.visibleIp(client.ipAddress()), shorten(client.userAgent()), device, now));
            throw new ApiException(HttpStatus.UNAUTHORIZED, badCredentials);
        }
        if (!ok) {
            loginHistory.save(new LoginHistory(user.getId(), false, demoAccounts.visibleIp(client.ipAddress()), shorten(client.userAgent()), device, now));
            throw new ApiException(HttpStatus.UNAUTHORIZED, badCredentials);
        }
        if (user.getStatus() != User.Status.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "This user has been disabled. Contact support.");
        }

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

    /** The passkey was checked by {@link PasskeyService}. It already proves possession and the person, so no code is asked. */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse passkeyLogin(User user, ClientInfo client) {
        if (user.getStatus() != User.Status.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "This user has been disabled. Contact support.");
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
        return signIn(user, client, newDevice, null, null);
    }

    /** Opens a session: a short-lived access token in the body, the refresh token for the cookie. */
    private AuthResponse signIn(User user, ClientInfo client, boolean newDevice, String challenge, String demoCode) {
        SessionService.Renewed s = sessions.open(user, client);
        return AuthResponse.session(jwt.issue(user, s.sessionId()), jwt.expirationSeconds(), UserDto.of(user), newDevice,
                challenge, demoCode, s.refreshToken());
    }

    /** A new access token for the browser's refresh token, which is replaced at the same time. */
    public AuthResponse refresh(String refreshToken, ClientInfo client) {
        SessionService.Renewed s = sessions.renew(refreshToken, client);
        return AuthResponse.session(jwt.issue(s.user(), s.sessionId()), jwt.expirationSeconds(), UserDto.of(s.user()),
                false, null, null, s.refreshToken());
    }

    public void logout(String refreshToken) {
        sessions.signOut(refreshToken);
    }

    // ------------------------------------------------------------------ passwords and sessions

    /**
     * Always answers the same way, whether or not the email exists, so it cannot be used to find customers.
     * When email is not set up (demo mode), the code is shown on screen only to a browser this customer already
     * trusts. Anyone else gets the same answer as for an unknown email, so nobody can take over another account.
     */
    @Transactional
    public ChallengeResponse forgotPassword(ForgotPasswordRequest req, ClientInfo client) {
        String message = "If an account exists for that email, we sent a reset code. It is valid for 15 minutes.";
        return users.findByEmailIgnoreCase(req.email().trim())
                .filter(u -> u.getStatus() == User.Status.ACTIVE)
                .map(u -> {
                    CodeService.Issued issued = codes.issue(u, Purpose.PASSWORD_RESET, RESET_CODE_TTL);
                    audit.log(u.getEmail(), "PASSWORD_RESET_REQUESTED", "user:" + u.getId(), null);
                    String shown = mail.deliverCode(u, "reset your password", issued.code(), RESET_CODE_TTL);
                    if (shown != null && !devices.isTrusted(u.getId(), DeviceService.normalise(client.deviceId()))) shown = null;
                    return new ChallengeResponse(issued.challenge(), shown, message);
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
        sessions.revokeAll(user.getId(), "PASSWORD_RESET");
        alerts.notify(user, "PASSWORD_RESET", Alert.Severity.CRITICAL,
                "Your password was reset and all other sessions were signed out. If this was not you, contact support now.", null);
        audit.log(user.getEmail(), "PASSWORD_RESET", "user:" + user.getId(), "all sessions revoked");
    }

    /** Returns a new session because changing the password signs out every existing one, this one included. */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse changePassword(Long userId, ChangePasswordRequest req, ClientInfo client) {
        User user = user(userId);
        demoAccounts.guard(user, "change the password");
        guard.confirm(user, req.currentPassword(), "Current password is incorrect");
        if (encoder.matches(req.newPassword(), user.getPasswordHash())) {
            throw ApiException.badRequest("The new password must be different");
        }
        user.setPasswordHash(encoder.encode(req.newPassword()));
        user.setPasswordChangedAt(clock.instant());
        user.revokeTokens();
        sessions.revokeAll(userId, "PASSWORD_CHANGED");
        alerts.notify(user, "PASSWORD_CHANGED", Alert.Severity.WARNING,
                "Your password was changed and other sessions were signed out. Large transfers in the next 24 hours get extra checks.", null);
        audit.log(user.getEmail(), "PASSWORD_CHANGED", "user:" + userId, "all sessions revoked");
        return signIn(user, client, false, null, null);
    }

    @Transactional
    public void logoutEverywhere(Long userId) {
        User user = user(userId);
        demoAccounts.guard(user, "sign out every device");
        user.revokeTokens();
        sessions.revokeAll(userId, "SIGNED_OUT_EVERYWHERE");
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
            if (phone != null && users.findByPhoneHash(cipher.lookupHash(phone)).filter(o -> !o.getId().equals(userId)).isPresent()) {
                throw ApiException.conflict("This mobile number is already linked to another SecurePay account");
            }
            user.setPhone(phone, cipher);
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
        return PageDto.of(loginHistory.findByUserIdOrderByCreatedAtDesc(userId, PageDto.request(page, size, 100)),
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
