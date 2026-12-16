package com.securepay.controller;

import com.securepay.live.LiveUpdates;
import com.securepay.security.AuthUser;
import com.securepay.security.TokenVerifier;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class LiveController {

    private final LiveUpdates live;
    private final TokenVerifier tokens;

    public LiveController(LiveUpdates live, TokenVerifier tokens) {
        this.live = live;
        this.tokens = tokens;
    }

    /**
     * Live updates as Server-Sent Events. The token comes in the Authorization header like any other call (the
     * browser reads the stream with fetch, not EventSource), so it never appears in a URL or an access log.
     */
    @GetMapping("/api/live")
    public SseEmitter stream(@AuthenticationPrincipal AuthUser user, @RequestHeader("Authorization") String authorization,
                             HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no"); // nginx: pass each event on at once
        return live.open(user.id(), user.isAdmin(), request.getRemoteAddr(),
                () -> tokens.verify(authorization).filter(user::equals).isPresent());
    }
}
