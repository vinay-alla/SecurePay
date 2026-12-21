package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

/** A webhook delivery already processed; the unique (provider, event id) pair makes a retried delivery a no-op. */
@Entity
@Table(name = "webhook_events")
public class WebhookEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String provider;

    @Column(nullable = false)
    private String eventId;

    @Column(nullable = false)
    private String eventType;

    @Column(nullable = false)
    private Instant receivedAt;

    protected WebhookEvent() {
    }

    public WebhookEvent(String provider, String eventId, String eventType, Instant receivedAt) {
        this.provider = provider;
        this.eventId = eventId;
        this.eventType = eventType;
        this.receivedAt = receivedAt;
    }
}
