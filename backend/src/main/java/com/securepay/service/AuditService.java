package com.securepay.service;

import com.securepay.model.AuditLog;
import com.securepay.repository.AuditLogRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;

/**
 * Writes append-only audit records. Callers must never pass passwords, OTPs or tokens.
 * Runs inside the caller's database transaction, so an audit row exists only if the action really happened.
 */
@Service
public class AuditService {

    private final AuditLogRepository repo;
    private final Clock clock;

    public AuditService(AuditLogRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    public void log(String actor, String action, String target, String details) {
        repo.save(new AuditLog(actor, action, target, truncate(details), clock.instant()));
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 1000 ? s : s.substring(0, 997) + "...";
    }
}
