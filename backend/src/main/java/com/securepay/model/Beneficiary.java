package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "beneficiaries")
public class Beneficiary {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(nullable = false)
    private String accountNumber;

    @Column(nullable = false)
    private String nickname;

    @Column(nullable = false)
    private Instant createdAt;

    protected Beneficiary() {
    }

    public Beneficiary(User user, String accountNumber, String nickname, Instant createdAt) {
        this.user = user;
        this.accountNumber = accountNumber;
        this.nickname = nickname;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public String getAccountNumber() { return accountNumber; }
    public String getNickname() { return nickname; }
    public Instant getCreatedAt() { return createdAt; }
}
