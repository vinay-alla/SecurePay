package com.securepay.security;

import com.securepay.config.SecurePayProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Fixed-window rate limits per client IP:
 * <ul>
 *   <li>sign-in, registration and password-reset endpoints: login-requests-per-minute;</li>
 *   <li>new accounts: registrations-per-hour (also caps the verification emails one visitor can trigger);</li>
 *   <li>every /api request: api-requests-per-minute, so a public demo link cannot be hammered.</li>
 * </ul>
 * A limit of 0 turns that check off. Behind a proxy set FORWARD_HEADERS_STRATEGY=native so the client IP is
 * the visitor's, not the proxy's.
 * Payments have their own limit per customer: see {@link PaymentRateLimitFilter}.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    /** Unauthenticated endpoints that attackers could hammer; all are rate limited per IP. */
    public static final Set<String> PUBLIC_AUTH_PATHS = Set.of(
            "/api/auth/register", "/api/auth/login", "/api/auth/login/verify",
            "/api/auth/login/passkey/options", "/api/auth/login/passkey",
            "/api/auth/forgot-password", "/api/auth/reset-password");

    private static final long MINUTE = 60_000;
    private static final long HOUR = 3_600_000;

    private final RateLimiter limiter;
    private final SecurePayProperties.Security limits;

    public RateLimitFilter(SecurePayProperties props, RateLimiter limiter) {
        this.limits = props.security();
        this.limiter = limiter;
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

        if (post && PUBLIC_AUTH_PATHS.contains(path)
                && !limiter.allow("auth:" + ip, limits.loginRequestsPerMinute(), MINUTE)) {
            reject(response, "Too many attempts. Wait a minute and try again.");
            return;
        }
        if (post && "/api/auth/register".equals(path)
                && !limiter.allow("register:" + ip, limits.registrationsPerHour(), HOUR)) {
            reject(response, "Too many new accounts from this network. Try again in an hour, or use the demo login.");
            return;
        }
        if (!limiter.allow("api:" + ip, limits.apiRequestsPerMinute(), MINUTE)) {
            reject(response, "Too many requests. Slow down and try again in a minute.");
            return;
        }
        chain.doFilter(request, response);
    }

    static void reject(HttpServletResponse response, String message) throws IOException {
        response.setStatus(429);
        response.setHeader("Retry-After", "60");
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"" + message + "\"}");
    }
}
