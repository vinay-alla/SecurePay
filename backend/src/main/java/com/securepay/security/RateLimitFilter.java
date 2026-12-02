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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window rate limits per client IP:
 * <ul>
 *   <li>sign-in, registration and password-reset endpoints: login-requests-per-minute;</li>
 *   <li>new accounts: registrations-per-hour (also caps the verification emails one visitor can trigger);</li>
 *   <li>every /api request: api-requests-per-minute, so a public demo link cannot be hammered.</li>
 * </ul>
 * A limit of 0 turns that check off. Behind a proxy set FORWARD_HEADERS_STRATEGY=native so the client IP is
 * the visitor's, not the proxy's. In-memory, so it works for a single backend instance; use Redis for several.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    /** Unauthenticated endpoints that attackers could hammer; all are rate limited per IP. */
    public static final Set<String> PUBLIC_AUTH_PATHS = Set.of(
            "/api/auth/register", "/api/auth/login", "/api/auth/login/verify",
            "/api/auth/forgot-password", "/api/auth/reset-password");

    private record Window(long slot, int count) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final SecurePayProperties.Security limits;
    private final Clock clock;

    public RateLimitFilter(SecurePayProperties props, Clock clock) {
        this.limits = props.security();
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ip = request.getRemoteAddr();
        String path = request.getRequestURI();
        boolean post = "POST".equals(request.getMethod());
        long now = clock.millis();

        if (post && PUBLIC_AUTH_PATHS.contains(path)
                && !allow("auth:" + ip, now / 60_000, limits.loginRequestsPerMinute())) {
            reject(response, "Too many attempts. Wait a minute and try again.");
            return;
        }
        if (post && "/api/auth/register".equals(path)
                && !allow("register:" + ip, now / 3_600_000, limits.registrationsPerHour())) {
            reject(response, "Too many new accounts from this network. Try again in an hour, or use the demo login.");
            return;
        }
        if (!allow("api:" + ip, now / 60_000, limits.apiRequestsPerMinute())) {
            reject(response, "Too many requests. Slow down and try again in a minute.");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean allow(String key, long slot, int limit) {
        if (limit <= 0) return true;
        Window w = windows.compute(key, (k, old) ->
                old == null || old.slot() != slot ? new Window(slot, 1) : new Window(slot, old.count() + 1));
        if (windows.size() > 50_000) {
            windows.clear(); // crude memory bound; only ever loosens limits for one window
        }
        return w.count() <= limit;
    }

    private static void reject(HttpServletResponse response, String message) throws IOException {
        response.setStatus(429);
        response.setHeader("Retry-After", "60");
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"" + message + "\"}");
    }

    /** Forget all counters (demo reset, tests). */
    public void reset() {
        windows.clear();
    }
}
