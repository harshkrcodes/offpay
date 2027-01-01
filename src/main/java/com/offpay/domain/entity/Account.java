package com.offpay.domain.entity;

import com.offpay.domain.Money;
import com.offpay.domain.enums.AccountStatus;
import com.offpay.exception.InsufficientFundsException;
import com.offpay.exception.InvalidAccountStateException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "accounts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "handle", nullable = false, length = 64)
    private String handle;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "available_balance", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal availableBalance = BigDecimal.ZERO;

    @Setter
    @Column(name = "offline_locked_cap", nullable = false, precision = 19, scale = 4)
    @Builder.Default
    private BigDecimal offlineLockedCap = BigDecimal.ZERO;

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    @Builder.Default
    private AccountStatus status = AccountStatus.ACTIVE;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public void ensureActive() {
        if (status != AccountStatus.ACTIVE) {
            throw new InvalidAccountStateException(id, String.valueOf(status));
        }
    }

    public void credit(BigDecimal amount) {
        Money.requirePositive(amount);
        ensureActive();
        availableBalance = Money.normalize(availableBalance.add(amount));
    }

    public void debit(BigDecimal amount) {
        Money.requirePositive(amount);
        ensureActive();
        if (availableBalance.compareTo(amount) < 0) {
            throw new InsufficientFundsException(id, amount, availableBalance);
        }
        availableBalance = Money.normalize(availableBalance.subtract(amount));
    }

    /** Moves funds from the available balance into the offline reserve (offlineLockedCap). */
    public void reserveForOffline(BigDecimal amount) {
        debit(amount);
        offlineLockedCap = Money.normalize(offlineLockedCap.add(amount));
    }

    /** Spends from the offline reserve when an offline payment settles. */
    public void consumeOfflineReserve(BigDecimal amount) {
        Money.requirePositive(amount);
        ensureActive();
        if (offlineLockedCap.compareTo(amount) < 0) {
            throw new IllegalStateException("Offline reserve invariant violated for account " + id);
        }
        offlineLockedCap = Money.normalize(offlineLockedCap.subtract(amount));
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
