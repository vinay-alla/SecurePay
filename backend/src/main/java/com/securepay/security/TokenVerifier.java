package com.securepay.security;

import com.securepay.service.SessionService;
import com.securepay.model.User;
import com.securepay.repository.UserRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Decides whether a token still stands for a signed-in user. Used per request, and repeatedly by live streams. */
@Component
public class TokenVerifier {

    private final JwtService jwtService;
    private final UserRepository users;
    private final SessionService sessions;

    public TokenVerifier(JwtService jwtService, UserRepository users, SessionService sessions) {
        this.sessions = sessions;
        this.jwtService = jwtService;
        this.users = users;
    }

    /** The user and session are re-read every time, so a disabled user or ended session loses access at once. */
    public Optional<AuthUser> verify(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) return Optional.empty();
        return jwtService.parse(authorizationHeader.substring(7))
                .flatMap(claims -> users.findById(claims.userId())
                        // a token from before "sign out everywhere" or a password change is rejected
                        .filter(u -> u.getTokenVersion() == claims.tokenVersion())
                        .filter(u -> u.getStatus() == User.Status.ACTIVE)
                        .filter(u -> sessions.isActive(claims.sessionId(), u.getId()))
                        .map(u -> new AuthUser(u.getId(), u.getEmail(), u.getRole().name(), claims.sessionId())));
    }
}
