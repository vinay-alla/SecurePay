package com.securepay.security;

import com.securepay.config.SecurePayProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window rate limit on the login and registration endpoints, per client IP.
 * In-memory, so it only works for a single backend instance; use Redis for several.
 */
@Component
public class AuthRateLimitFilter extends OncePerRequestFilter {

    /** Unauthenticated endpoints that attackers could hammer; all are rate limited per IP. */
    public static final java.util.Set<String> PUBLIC_AUTH_PATHS = java.util.Set.of(
            "/api/auth/register", "/api/auth/login", "/api/auth/login/verify",
            "/api/auth/forgot-password", "/api/auth/reset-password");

    private record Window(long minute, int count) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final int limitPerMinute;
    private final Clock clock;

    public AuthRateLimitFilter(SecurePayProperties props, Clock clock) {
        this.limitPerMinute = props.security().loginRequestsPerMinute();
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !"POST".equals(request.getMethod()) || !PUBLIC_AUTH_PATHS.contains(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long minute = clock.millis() / 60_000;
        String ip = request.getRemoteAddr();
        Window w = windows.compute(ip, (k, old) ->
                old == null || old.minute() != minute ? new Window(minute, 1) : new Window(minute, old.count() + 1));
        if (windows.size() > 10_000) {
            windows.entrySet().removeIf(e -> e.getValue().minute() != minute);
        }
        if (w.count() > limitPerMinute) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.getWriter().write("{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"Too many attempts. Wait a minute and try again.\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
