package com.damianp.payflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "accounts")
public class Account {

    @Id
    private UUID id;

    @Column(name = "owner_name", nullable = false, length = 120)
    private String ownerName;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_kind", nullable = false, length = 20)
    private AccountKind accountKind;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Account() {
    }

    public Account(UUID id, String ownerName, String currency, BigDecimal initialBalance, Instant now) {
        this.id = id;
        this.ownerName = ownerName;
        this.currency = currency;
        this.balance = initialBalance;
        this.status = AccountStatus.ACTIVE;
        this.accountKind = AccountKind.CUSTOMER;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void credit(BigDecimal amount, Instant now) {
        this.balance = this.balance.add(amount);
        this.updatedAt = now;
    }

    public void debit(BigDecimal amount, Instant now) {
        this.balance = this.balance.subtract(amount);
        this.updatedAt = now;
    }

    public boolean isSystemAccount() {
        return accountKind == AccountKind.FUNDING;
    }

    public UUID getId() {
        return id;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public AccountKind getAccountKind() {
        return accountKind;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
