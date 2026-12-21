package com.securepay.security;

import com.securepay.config.SecurePayProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.stereotype.Component;

/**
 * Browser security headers for the app and the API. Content-Security-Policy allows only this site's own scripts
 * (Vite builds none inline), plus Razorpay's checkout when card top-ups are configured. Styles may be inline because
 * React sets style attributes. The API documentation pages and the dev database console bring their own inline
 * scripts, so they are left without a policy.
 */
@Component
public class SecurityHeaders implements HeaderWriter {

    private static final String RAZORPAY = " https://checkout.razorpay.com https://api.razorpay.com https://lumberjack.razorpay.com";

    private final String policy;

    public SecurityHeaders(SecurePayProperties props) {
        String rzp = props.razorpay().enabled() ? RAZORPAY : "";
        this.policy = "default-src 'self'; script-src 'self'" + rzp + "; style-src 'self' 'unsafe-inline'; "
                + "img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'" + rzp + "; "
                + "frame-src 'self'" + rzp + "; media-src 'self' blob:; worker-src 'self'; manifest-src 'self'; "
                + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'";
    }

    @Override
    public void writeHeaders(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Referrer-Policy", "same-origin");
        response.setHeader("Permissions-Policy", "camera=(self), microphone=(), geolocation=(), payment=(self), usb=()");
        response.setHeader("Cross-Origin-Opener-Policy", "same-origin-allow-popups");
        String path = request.getRequestURI();
        if (!path.startsWith("/swagger-ui") && !path.startsWith("/h2-console") && !path.startsWith("/v3/api-docs")) {
            response.setHeader("Content-Security-Policy", policy);
        }
    }
}
