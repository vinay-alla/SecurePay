package com.securepay.dto;

import com.securepay.model.Alert;

import java.time.Instant;

/** channels lists where the alert was delivered: "IN_APP", or "IN_APP,EMAIL" once the email has been sent. */
public record AlertDto(Long id, String type, String severity, String message, boolean read, Long transactionId,
                       String channels, Instant createdAt) {
    public static AlertDto of(Alert a) {
        return new AlertDto(a.getId(), a.getType(), a.getSeverity().name(), a.getMessage(), a.isRead(),
                a.getTransactionId(), a.getChannels(), a.getCreatedAt());
    }
}
