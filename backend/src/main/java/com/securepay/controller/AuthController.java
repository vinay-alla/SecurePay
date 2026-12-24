package com.securepay.controller;

import java.time.Duration;
import org.springframework.http.ResponseCookie;
import org.springframework.http.HttpHeaders;
import jakarta.servlet.http.HttpServletResponse;
import com.securepay.service.SessionService;
import com.securepay.exception.ApiException;
import com.securepay.config.SecurePayProperties;
import com.securepay.dto.AuthDtos.*;
import com.securepay.dto.PageDto;
import com.securepay.security.AuthUser;
import com.securepay.service.AuthService;
import com.securepay.service.DeviceService;
import com.securepay.service.PasskeyService;
import com.securepay.service.TotpService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService auth;
    private final DeviceService devices;
    private final TotpService totp;
    private final SessionService sessions;
    private final PasskeyService passkeys;
    private final SecurePayProperties props;

    public AuthController(AuthService auth, DeviceService devices, TotpService totp, SessionService sessions,
                          PasskeyService passkeys, SecurePayProperties props) {
        this.passkeys = passkeys;
        this.sessions = sessions;
        this.props = props;
        this.auth = auth;
        this.devices = devices;
        this.totp = totp;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http, HttpServletResponse res) {
        return withCookie(auth.register(req, client(http)), http, res);
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest req, HttpServletRequest http, HttpServletResponse res) {
        return withCookie(auth.login(req, client(http)), http, res);
    }

    /** Second step of sign-in when two-step verification is on. */
    @PostMapping("/login/verify")
    public AuthResponse verifyLogin(@Valid @RequestBody VerifyCodeRequest req, HttpServletRequest http,
                                    HttpServletResponse res) {
        return withCookie(auth.verifyLogin(req, client(http)), http, res);
    }

    /**
     * A new access token for the refresh cookie, which is replaced at the same time. Called by the app on start-up and
     * whenever the access token runs out (it lasts 15 minutes and is kept only in memory, never in storage).
     */
    @PostMapping("/refresh")
    public AuthResponse refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
                                HttpServletRequest http, HttpServletResponse res) {
        checkOrigin(http);
        try {
            return withCookie(auth.refresh(refreshToken, client(http)), http, res);
        } catch (ApiException e) {
            clearCookie(http, res);
            throw e;
        }
    }

    @PostMapping("/logout")
    public Map<String, String> logout(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
                                      HttpServletRequest http, HttpServletResponse res) {
        checkOrigin(http);
        auth.logout(refreshToken);
        clearCookie(http, res);
        return Map.of("message", "Signed out");
    }

    @GetMapping("/sessions")
    public List<SessionDto> sessions(@AuthenticationPrincipal AuthUser user) {
        return sessions.list(user.id(), user.sessionId());
    }

    @DeleteMapping("/sessions/{id}")
    public Map<String, String> endSession(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        sessions.revoke(user.id(), id);
        return Map.of("message", "That browser was signed out");
    }

    @PostMapping("/forgot-password")
    public ChallengeResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest req, HttpServletRequest http) {
        return auth.forgotPassword(req, client(http));
    }

    @PostMapping("/reset-password")
    public Map<String, String> resetPassword(@Valid @RequestBody ResetPasswordRequest req) {
        auth.resetPassword(req);
        return Map.of("message", "Password reset. Sign in with your new password.");
    }

    @GetMapping("/me")
    public UserDto me(@AuthenticationPrincipal AuthUser user) {
        return auth.me(user.id());
    }

    @PatchMapping("/profile")
    public UserDto updateProfile(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody UpdateProfileRequest req) {
        return auth.updateProfile(user.id(), req);
    }

    @PostMapping("/verify-email/resend")
    public ChallengeResponse resendEmailCode(@AuthenticationPrincipal AuthUser user) {
        return auth.resendEmailVerification(user.id());
    }

    @PostMapping("/verify-email")
    public UserDto verifyEmail(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody VerifyCodeRequest req) {
        return auth.verifyEmail(user.id(), req);
    }

    @PostMapping("/change-password")
    public AuthResponse changePassword(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody ChangePasswordRequest req,
                                       HttpServletRequest http, HttpServletResponse res) {
        return withCookie(auth.changePassword(user.id(), req, client(http)), http, res);
    }

    @PostMapping("/logout-all")
    public Map<String, String> logoutAll(@AuthenticationPrincipal AuthUser user, HttpServletRequest http,
                                         HttpServletResponse res) {
        auth.logoutEverywhere(user.id());
        clearCookie(http, res);
        return Map.of("message", "Signed out on every device");
    }

    @GetMapping("/login-history")
    public PageDto<LoginHistoryDto> loginHistory(@AuthenticationPrincipal AuthUser user,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return auth.loginHistory(user.id(), page, size);
    }

    @GetMapping("/devices")
    public List<DeviceDto> devices(@AuthenticationPrincipal AuthUser user,
                                   @RequestHeader(value = "X-Device-Id", required = false) String deviceId) {
        return devices.list(user.id(), deviceId);
    }

    @PatchMapping("/devices/{id}")
    public Map<String, String> setTrusted(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                          @RequestParam boolean trusted) {
        devices.setTrusted(user.id(), id, trusted);
        return Map.of("message", trusted ? "Device trusted" : "Device trust removed");
    }

    // ------------------------------------------------------------------ authenticator app (TOTP)

    @GetMapping("/totp")
    public TotpStatusResponse totpStatus(@AuthenticationPrincipal AuthUser user) {
        TotpService.Status s = totp.status(user.id());
        return new TotpStatusResponse(s.enabled(), s.recoveryCodesLeft());
    }

    /** Step 1: a new secret and otpauth:// URI for the QR code. Not active until confirmed. */
    @PostMapping("/totp/setup")
    public TotpSetupResponse totpSetup(@AuthenticationPrincipal AuthUser user) {
        TotpService.Setup s = totp.startSetup(user.id());
        return new TotpSetupResponse(s.secret(), s.otpauthUri());
    }

    /** Step 2: confirm with a code from the app; returns the one-time recovery codes. */
    @PostMapping("/totp/enable")
    public RecoveryCodesResponse totpEnable(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody TotpCodeRequest req) {
        return new RecoveryCodesResponse(totp.enable(user.id(), req.code().trim()));
    }

    @PostMapping("/totp/disable")
    public Map<String, String> totpDisable(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody TotpDisableRequest req) {
        totp.disable(user.id(), req.password(), req.code());
        return Map.of("message", "Authenticator sign-in is off");
    }

    // ------------------------------------------------------------------ passkeys

    /** Passkey sign-in, step 1: a one-time challenge. */
    @PostMapping("/login/passkey/options")
    public PasskeyOptions passkeyLoginOptions() {
        return passkeys.startSignIn();
    }

    /** Passkey sign-in, step 2: the signed challenge. Takes the place of password and code. */
    @PostMapping("/login/passkey")
    public AuthResponse passkeyLogin(@Valid @RequestBody PasskeyLoginRequest req, HttpServletRequest http, HttpServletResponse res) {
        return withCookie(passkeys.finishSignIn(req.ceremony(), req.credential(), client(http)), http, res);
    }

    @GetMapping("/passkeys")
    public List<PasskeyDto> passkeys(@AuthenticationPrincipal AuthUser user) {
        return passkeys.list(user.id());
    }

    @PostMapping("/passkeys/options")
    public PasskeyOptions passkeyOptions(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AddPasskeyRequest req) {
        return passkeys.startAdding(user.id(), req.password());
    }

    @PostMapping("/passkeys")
    @ResponseStatus(HttpStatus.CREATED)
    public PasskeyDto addPasskey(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody NewPasskeyRequest req) {
        return passkeys.finishAdding(user.id(), req.ceremony(), req.label(), req.credential());
    }

    @DeleteMapping("/passkeys/{id}")
    public Map<String, String> removePasskey(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        passkeys.remove(user.id(), id);
        return Map.of("message", "Passkey removed");
    }

    // ------------------------------------------------------------------ refresh cookie

    static final String REFRESH_COOKIE = "sp_refresh";
    static final String CLIENT_HEADER = "X-SecurePay-Client";

    private AuthResponse withCookie(AuthResponse r, HttpServletRequest http, HttpServletResponse res) {
        if (r.refreshToken() != null) {
            res.addHeader(HttpHeaders.SET_COOKIE, cookie(r.refreshToken(), Duration.ofDays(props.security().sessionMaxDays()), http));
        }
        return r;
    }

    private void clearCookie(HttpServletRequest http, HttpServletResponse res) {
        res.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO, http));
    }

    /** HttpOnly: page scripts cannot read it. Strict: never sent with a request started by another site. */
    private static String cookie(String value, Duration maxAge, HttpServletRequest http) {
        return ResponseCookie.from(REFRESH_COOKIE, value).httpOnly(true).secure(http.isSecure()).sameSite("Strict")
                .path("/api/auth").maxAge(maxAge).build().toString();
    }

    /**
     * The refresh cookie is sent automatically by the browser, so these two endpoints also need proof that the call
     * came from the app itself: a custom header (other sites cannot add one without a CORS preflight, which this server
     * refuses them) and, when the browser sends it, an Origin that is this site or an allowed frontend.
     */
    private void checkOrigin(HttpServletRequest http) {
        if (http.getHeader(CLIENT_HEADER) == null) throw new ApiException(HttpStatus.FORBIDDEN, "Missing " + CLIENT_HEADER + " header");
        String origin = http.getHeader("Origin");
        if (origin == null) return;
        String self = http.getScheme() + "://" + http.getServerName()
                + (http.getServerPort() == 80 || http.getServerPort() == 443 ? "" : ":" + http.getServerPort());
        if (!origin.equalsIgnoreCase(self) && !props.corsOrigins().contains(origin)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Requests from " + origin + " are not allowed");
        }
    }

    static ClientInfo client(HttpServletRequest http) {
        return new ClientInfo(http.getRemoteAddr(), http.getHeader("User-Agent"), http.getHeader("X-Device-Id"));
    }
}
