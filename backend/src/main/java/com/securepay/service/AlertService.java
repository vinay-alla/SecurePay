package com.securepay.service;

import com.securepay.dto.AlertDto;
import com.securepay.dto.PageDto;
import com.securepay.exception.ApiException;
import com.securepay.model.Alert;
import com.securepay.model.User;
import com.securepay.repository.AlertRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;

/**
 * Notifications: always in the app, and warnings also by email when mail is configured and the customer has verified the
 * address (an unverified one may belong to somebody else).
 */
@Service
public class AlertService {

    private final AlertRepository repo;
    private final MailService mail;
    private final Clock clock;

    public AlertService(AlertRepository repo, MailService mail, Clock clock) {
        this.repo = repo;
        this.mail = mail;
        this.clock = clock;
    }

    public void notify(User user, String type, Alert.Severity severity, String message, Long transactionId) {
        Long id = repo.save(new Alert(user, type, severity, message, transactionId, clock.instant())).getId();
        if (severity == Alert.Severity.INFO || !user.isEmailVerified() || !mail.reaches(user.getEmail())) return;
        String email = user.getEmail();
        String name = user.getFullName();
        afterCommit(() -> mail.sendAlert(email, name, type, message, () -> repo.markEmailed(id)));
    }

    /** A payment that is rolled back must not have sent an email about itself. */
    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    @Transactional(readOnly = true)
    public PageDto<AlertDto> list(Long userId, int page, int size) {
        return PageDto.of(repo.findByUserIdOrderByCreatedAtDesc(userId, PageDto.request(page, size, 100)),
                AlertDto::of);
    }

    @Transactional(readOnly = true)
    public long unreadCount(Long userId) {
        return repo.countByUserIdAndReadFalse(userId);
    }

    @Transactional
    public void markRead(Long userId, Long alertId) {
        Alert alert = repo.findById(alertId)
                .filter(a -> a.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Notification not found"));
        alert.setRead(true);
    }

    @Transactional
    public void markAllRead(Long userId) {
        repo.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, 500))
                .forEach(a -> a.setRead(true));
    }
}
