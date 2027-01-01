package com.offpay.domain.entity;

import com.offpay.domain.Money;
import com.offpay.domain.enums.EntrySide;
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
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/** One leg of a journal. Use {@link #debit} / {@link #credit} so signed_delta always matches the DB CHECK. */
@Entity
@Immutable
@Table(name = "ledger_postings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LedgerPosting {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "posting_id", nullable = false, updatable = false)
    private UUID postingId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "journal_id", nullable = false, updatable = false)
    private JournalEntry journal;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, updatable = false)
    private Account account;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_side", nullable = false, length = 6, updatable = false)
    private EntrySide entrySide;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal amount;

    @Column(name = "signed_delta", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal signedDelta;

    @Column(name = "balance_after", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal balanceAfter;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public static LedgerPosting debit(JournalEntry journal, Account account, BigDecimal amount,
                                      BigDecimal balanceAfter) {
        Money.requirePositive(amount);
        BigDecimal normalized = Money.normalize(amount);
        return new LedgerPosting(null, journal, account, EntrySide.DEBIT, normalized, normalized.negate(),
                Money.normalize(balanceAfter), null);
    }

    public static LedgerPosting credit(JournalEntry journal, Account account, BigDecimal amount,
                                       BigDecimal balanceAfter) {
        Money.requirePositive(amount);
        BigDecimal normalized = Money.normalize(amount);
        return new LedgerPosting(null, journal, account, EntrySide.CREDIT, normalized, normalized,
                Money.normalize(balanceAfter), null);
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }
}
