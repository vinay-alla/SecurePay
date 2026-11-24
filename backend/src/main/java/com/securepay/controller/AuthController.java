package com.securepay.controller;

import com.securepay.dto.AuthDtos.*;
import com.securepay.dto.PageDto;
import com.securepay.security.AuthUser;
import com.securepay.service.AuthService;
import com.securepay.service.DeviceService;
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

    public AuthController(AuthService auth, DeviceService devices) {
        this.auth = auth;
        this.devices = devices;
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

    @GetMapping("/me")
    public UserDto me(@AuthenticationPrincipal AuthUser user) {
        return auth.me(user.id());
    }

    @PostMapping("/change-password")
    public Map<String, String> changePassword(@AuthenticationPrincipal AuthUser user,
                                              @Valid @RequestBody ChangePasswordRequest req) {
        auth.changePassword(user.id(), req);
        return Map.of("message", "Password updated");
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

    static ClientInfo client(HttpServletRequest http) {
        return new ClientInfo(http.getRemoteAddr(), http.getHeader("User-Agent"), http.getHeader("X-Device-Id"));
    }
}
