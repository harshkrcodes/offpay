package com.offpay.domain.entity;

import com.offpay.domain.Money;
import com.offpay.domain.enums.AllowanceStatus;
import com.offpay.exception.OfflineAllowanceException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "offline_allowances")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder
public class OfflineAllowance {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "lock_id", nullable = false, updatable = false)
    private UUID lockId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, updatable = false)
    private Account account;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "device_id", nullable = false, updatable = false)
    private RegisteredDevice device;

    @Column(name = "allocated_amount", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal allocatedAmount;

    @Column(name = "remaining_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal remainingAmount;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    @Builder.Default
    private AllowanceStatus status = AllowanceStatus.ACTIVE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public boolean isExpiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }

    /** Spends from the allowance; callers must hold the row lock (findByIdForUpdate). */
    public void consume(BigDecimal amount, Instant now) {
        Money.requirePositive(amount);
        if (status != AllowanceStatus.ACTIVE) {
            throw OfflineAllowanceException.notActive(lockId);
        }
        if (isExpiredAt(now)) {
            throw OfflineAllowanceException.expired(lockId);
        }
        if (remainingAmount.compareTo(amount) < 0) {
            throw OfflineAllowanceException.exceeded(lockId);
        }
        remainingAmount = Money.normalize(remainingAmount.subtract(amount));
        if (remainingAmount.signum() == 0) {
            status = AllowanceStatus.EXHAUSTED;
        }
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
