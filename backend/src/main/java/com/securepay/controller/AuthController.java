package com.securepay.controller;

import com.securepay.dto.AuthDtos.*;
import com.securepay.dto.PageDto;
import com.securepay.security.AuthUser;
import com.securepay.service.AuthService;
import com.securepay.service.DeviceService;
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

    public AuthController(AuthService auth, DeviceService devices, TotpService totp) {
        this.auth = auth;
        this.devices = devices;
        this.totp = totp;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http) {
        return auth.register(req, client(http));
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        return auth.login(req, client(http));
    }

    /** Second step of sign-in when two-step verification is on. */
    @PostMapping("/login/verify")
    public AuthResponse verifyLogin(@Valid @RequestBody VerifyCodeRequest req, HttpServletRequest http) {
        return auth.verifyLogin(req, client(http));
    }

    @PostMapping("/forgot-password")
    public ChallengeResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest req) {
        return auth.forgotPassword(req);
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
    public AuthResponse changePassword(@AuthenticationPrincipal AuthUser user,
                                       @Valid @RequestBody ChangePasswordRequest req) {
        return auth.changePassword(user.id(), req);
    }

    @PostMapping("/logout-all")
    public Map<String, String> logoutAll(@AuthenticationPrincipal AuthUser user) {
        auth.logoutEverywhere(user.id());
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

    static ClientInfo client(HttpServletRequest http) {
        return new ClientInfo(http.getRemoteAddr(), http.getHeader("User-Agent"), http.getHeader("X-Device-Id"));
    }
}
