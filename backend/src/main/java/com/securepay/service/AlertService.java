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

import java.time.Clock;

/** In-app notifications. Email/SMS delivery would plug in here later. */
@Service
public class AlertService {

    private final AlertRepository repo;
    private final Clock clock;

    public AlertService(AlertRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    public void notify(User user, String type, Alert.Severity severity, String message, Long transactionId) {
        repo.save(new Alert(user, type, severity, message, transactionId, clock.instant()));
    }

    @Transactional(readOnly = true)
    public PageDto<AlertDto> list(Long userId, int page, int size) {
        return PageDto.of(repo.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(page, Math.min(size, 100))),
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
