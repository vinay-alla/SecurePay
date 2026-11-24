package com.securepay.dto;

import com.securepay.model.Alert;

import java.time.Instant;

public record AlertDto(Long id, String type, String severity, String message, boolean read, Long transactionId,
                       Instant createdAt) {
    public static AlertDto of(Alert a) {
        return new AlertDto(a.getId(), a.getType(), a.getSeverity().name(), a.getMessage(), a.isRead(),
                a.getTransactionId(), a.getCreatedAt());
    }
}
