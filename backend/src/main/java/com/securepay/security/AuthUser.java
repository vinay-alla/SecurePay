package com.securepay.security;

/** The signed-in user, available in controllers via @AuthenticationPrincipal. sessionId is the browser they use. */
public record AuthUser(Long id, String email, String role, Long sessionId) {

    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }
}
