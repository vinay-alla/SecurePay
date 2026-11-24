package com.securepay.security;

/** The signed-in user, available in controllers via @AuthenticationPrincipal. */
public record AuthUser(Long id, String email, String role) {

    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }
}
