package com.securepay.service;

import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import com.securepay.config.DemoAccounts;
import com.securepay.model.AuditLog;
import com.securepay.repository.AuditLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;

/**
 * Writes append-only audit records. Callers must never pass passwords, OTPs or tokens.
 * Runs inside the caller's database transaction, so an audit row exists only if the action really happened.
 */
@Service
public class AuditService {

    private final AuditLogRepository repo;
    private final Clock clock;
    private final DemoAccounts demoAccounts;

    public AuditService(AuditLogRepository repo, Clock clock, DemoAccounts demoAccounts) {
        this.demoAccounts = demoAccounts;
        this.repo = repo;
        this.clock = clock;
    }

    public void log(String actor, String action, String target, String details) {
        // PostgreSQL refuses to write here but H2 does not, so without this the tests would miss it.
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException(action + " is audited inside a read-only transaction");
        }
        repo.save(new AuditLog(actor, action, target, truncate(details), currentIp(), clock.instant()));
    }

    /** The address of the request being handled, or null for background jobs. Hidden on the public demo. */
    private String currentIp() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes web
                ? demoAccounts.visibleIp(web.getRequest().getRemoteAddr()) : null;
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 1000 ? s : s.substring(0, 997) + "...";
    }
}
