package com.securepay.model;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

@Entity
@Immutable
@Table(name = "fraud_case_notes")
public class FraudCaseNote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "case_id")
    private FraudCase fraudCase;

    @Column(nullable = false)
    private String author;

    @Column(nullable = false, length = 2000)
    private String note;

    @Column(nullable = false)
    private Instant createdAt;

    protected FraudCaseNote() {
    }

    public FraudCaseNote(FraudCase fraudCase, String author, String note, Instant createdAt) {
        this.fraudCase = fraudCase;
        this.author = author;
        this.note = note;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public FraudCase getFraudCase() { return fraudCase; }
    public String getAuthor() { return author; }
    public String getNote() { return note; }
    public Instant getCreatedAt() { return createdAt; }
}
