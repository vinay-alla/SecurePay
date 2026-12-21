package com.securepay.security;

import com.securepay.config.SecurePayProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Limits how many money-moving or code-checking calls one signed-in customer can make per minute, whatever network
 * they come from. Runs after {@link JwtAuthFilter}, because it counts per customer rather than per IP address.
 */
@Component
public class PaymentRateLimitFilter extends OncePerRequestFilter {

    private static final Pattern MONEY = Pattern.compile("/api/(transactions/.+|payments/.+|topups(/.*)?"
            + "|accounts/\\d+/(deposit|withdraw)|pay|pay/balance|pay/requests|pay/requests/\\d+/pay)");

    private final RateLimiter limiter;
    private final int perMinute;

    public PaymentRateLimitFilter(RateLimiter limiter, SecurePayProperties props) {
        this.limiter = limiter;
        this.perMinute = props.security().paymentRequestsPerMinute();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equals(request.getMethod()) || !MONEY.matcher(request.getRequestURI()).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthUser user
                && !limiter.allow("pay:" + user.id(), perMinute, 60_000)) {
            RateLimitFilter.reject(response, "Too many payment requests. Wait a minute and try again.");
            return;
        }
        chain.doFilter(request, response);
    }
}
