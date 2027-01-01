package com.offpay.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.domain.entity.LedgerPosting;
import com.offpay.domain.enums.AllowanceStatus;
import com.offpay.domain.enums.EntrySide;
import com.offpay.domain.enums.IdempotencyStatus;
import com.offpay.domain.enums.TxType;
import com.offpay.exception.DuplicateNonceException;
import com.offpay.exception.EnvelopeExpiredException;
import com.offpay.exception.IdempotencyConflictException;
import com.offpay.exception.InvalidPayloadException;
import com.offpay.exception.InvalidSignatureException;
import com.offpay.exception.OfflineAllowanceException;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SettlementServiceTest {

    private SettlementTestWorld world;

    @BeforeEach
    void setUp() {
        world = new SettlementTestWorld();
        world.lockAllowance("100", 60); // sender 900 available, 100 reserved, escrow 100
    }

    @Test
    void happyPathSettlesAtomicallyWithBalancedPostings() {
        UUID key = UUID.randomUUID();

        SettlementResponse response = world.settle(world.envelope(key, 1, "30"));

        assertThat(response.status()).isEqualTo("SETTLED");
        assertThat(response.replayed()).isFalse();
        assertThat(response.amount()).isEqualByComparingTo("30");

        // balances
        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo("30");
        assertThat(world.sender.getAvailableBalance()).isEqualByComparingTo("900");
        assertThat(world.sender.getOfflineLockedCap()).isEqualByComparingTo("70");
        assertThat(world.escrow().getAvailableBalance()).isEqualByComparingTo("70");
        assertThat(world.allowance().getRemainingAmount()).isEqualByComparingTo("70");
        assertThat(world.allowance().getStatus()).isEqualTo(AllowanceStatus.ACTIVE);
        assertThat(world.device.getLastSeenNonce()).isEqualTo(1L);

        // journal + postings
        var journals = world.journalsOfType(TxType.P2P_SETTLEMENT);
        assertThat(journals).hasSize(1);
        assertThat(journals.get(0).getIdempotencyKey()).isEqualTo(key);
        assertThat(journals.get(0).getJournalId()).isEqualTo(response.journalId());
        var settlementPostings = world.postings.stream()
                .filter(p -> p.getJournal() == journals.get(0)).toList();
        assertThat(settlementPostings).hasSize(2);
        LedgerPosting debit = settlementPostings.stream().filter(p -> p.getEntrySide() == EntrySide.DEBIT)
                .findFirst().orElseThrow();
        LedgerPosting credit = settlementPostings.stream().filter(p -> p.getEntrySide() == EntrySide.CREDIT)
                .findFirst().orElseThrow();
        assertThat(debit.getAccount()).isSameAs(world.escrow());
        assertThat(debit.getBalanceAfter()).isEqualByComparingTo("70");
        assertThat(credit.getAccount()).isSameAs(world.receiver);
        assertThat(credit.getBalanceAfter()).isEqualByComparingTo("30");
        assertThat(debit.getSignedDelta().add(credit.getSignedDelta())).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(world.netSignedDelta()).isEqualByComparingTo(BigDecimal.ZERO); // lock + settlement

        // idempotency record finalised
        var record = world.idempotency.get(key);
        assertThat(record.getStatus()).isEqualTo(IdempotencyStatus.SETTLED);
        assertThat(record.getResponseCode()).isEqualTo(200);
        assertThat(record.getJournal()).isSameAs(journals.get(0));
        assertThat(record.getResponseBody()).contains(response.journalId().toString());
    }

    @Test
    void spendingTheWholeAllowanceMarksItExhausted() {
        world.settle(world.envelope(UUID.randomUUID(), 1, "100"));

        assertThat(world.allowance().getStatus()).isEqualTo(AllowanceStatus.EXHAUSTED);
        assertThat(world.sender.getOfflineLockedCap()).isEqualByComparingTo("0");
        assertThat(world.escrow().getAvailableBalance()).isEqualByComparingTo("0");
    }

    @Test
    void replayingTheSameIdempotencyKeyReturnsCachedResultWithoutDoubleDebit() {
        UUID key = UUID.randomUUID();
        EncryptedPaymentEnvelope envelope = world.envelope(key, 1, "30");

        SettlementResponse first = world.settle(envelope);
        SettlementResponse second = world.settle(envelope);

        assertThat(second.replayed()).isTrue();
        assertThat(second.journalId()).isEqualTo(first.journalId());
        assertThat(second.settledAt()).isEqualTo(first.settledAt());
        assertThat(world.journalsOfType(TxType.P2P_SETTLEMENT)).hasSize(1);
        assertThat(world.postings).hasSize(4); // 2 lock legs + 2 settlement legs, none added by the replay
        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo("30");
        assertThat(world.allowance().getRemainingAmount()).isEqualByComparingTo("70");
        assertThat(world.device.getLastSeenNonce()).isEqualTo(1L);
    }

    @Test
    void replayWithAReSealedEnvelopeOfTheSamePaymentIsAlsoServedFromCache() {
        UUID key = UUID.randomUUID();
        long ttl = world.futureTtl();
        SettlementResponse first = world.settle(world.envelope(key, 1, ttl, "30", SettlementTestWorld.deviceKeys()));
        SettlementResponse second = world.settle(world.envelope(key, 1, ttl, "30", SettlementTestWorld.deviceKeys()));

        assertThat(second.replayed()).isTrue();
        assertThat(second.journalId()).isEqualTo(first.journalId());
        assertThat(world.journalsOfType(TxType.P2P_SETTLEMENT)).hasSize(1);
    }

    @Test
    void sameIdempotencyKeyWithDifferentPayloadIsRejected() {
        UUID key = UUID.randomUUID();
        world.settle(world.envelope(key, 1, "30"));

        assertThatThrownBy(() -> world.settle(world.envelope(key, 1, "31")))
                .isInstanceOf(IdempotencyConflictException.class);
        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo("30");
    }

    @Test
    void expiredTtlIsRejectedBeforeAnyDatabaseAccess() {
        EncryptedPaymentEnvelope expired =
                world.envelope(UUID.randomUUID(), 1, world.clock.millis() - 1, "10", SettlementTestWorld.deviceKeys());

        clearInvocations(world.deviceRepository, world.idempotencyRepository, world.allowanceRepository);

        assertThatThrownBy(() -> world.settle(expired)).isInstanceOf(EnvelopeExpiredException.class);
        verifyNoInteractions(world.deviceRepository, world.idempotencyRepository, world.allowanceRepository);
    }

    @Test
    void staleNonceIsRejectedAndNothingIsPosted() {
        world.settle(world.envelope(UUID.randomUUID(), 10, "10"));
        int postingsBefore = world.postings.size();

        assertThatThrownBy(() -> world.settle(world.envelope(UUID.randomUUID(), 5, "10")))
                .isInstanceOf(DuplicateNonceException.class);

        assertThat(world.postings).hasSize(postingsBefore);
        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo("10");
        assertThat(world.device.getLastSeenNonce()).isEqualTo(10L);
    }

    @Test
    void reusingASettledNonceUnderANewIdempotencyKeyIsRejected() {
        world.settle(world.envelope(UUID.randomUUID(), 1, "10"));

        assertThatThrownBy(() -> world.settle(world.envelope(UUID.randomUUID(), 1, "10")))
                .isInstanceOf(DuplicateNonceException.class);
        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo("10");
    }

    @Test
    void paymentLargerThanRemainingAllowanceIsRejected() {
        assertThatThrownBy(() -> world.settle(world.envelope(UUID.randomUUID(), 1, "100.0001")))
                .isInstanceOf(OfflineAllowanceException.class)
                .extracting("errorCode").isEqualTo("ALLOWANCE_EXCEEDED");

        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo("0");
        assertThat(world.allowance().getRemainingAmount()).isEqualByComparingTo("100");
        assertThat(world.journalsOfType(TxType.P2P_SETTLEMENT)).isEmpty();
    }

    @Test
    void expiredAllowanceCannotBeSpent() {
        // allowance lives 60 minutes; move its expiry into the past
        org.springframework.test.util.ReflectionTestUtils.setField(world.allowance(), "expiresAt",
                world.clock.instant().minusSeconds(1));

        assertThatThrownBy(() -> world.settle(world.envelope(UUID.randomUUID(), 1, "10")))
                .isInstanceOf(OfflineAllowanceException.class)
                .extracting("errorCode").isEqualTo("ALLOWANCE_NOT_AVAILABLE");
    }

    @Test
    void signatureFromAnotherKeyIsRejected() {
        EncryptedPaymentEnvelope forged = world.envelope(UUID.randomUUID(), 1, world.futureTtl(), "10",
                SettlementTestWorld.rsa());

        assertThatThrownBy(() -> world.settle(forged)).isInstanceOf(InvalidSignatureException.class);
        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo("0");
    }

    @Test
    void payloadNamingAnotherSendersAccountIsRejected() {
        var payload = new SettlementPayload(world.receiver.getId(), world.sender.getId(), BigDecimal.TEN,
                SettlementTestWorld.CURRENCY);
        EncryptedPaymentEnvelope envelope = world.envelope(payload, UUID.randomUUID(), 1, world.futureTtl(),
                SettlementTestWorld.deviceKeys());

        assertThatThrownBy(() -> world.settle(envelope)).isInstanceOf(InvalidPayloadException.class)
                .extracting("errorCode").isEqualTo("SENDER_ACCOUNT_MISMATCH");
    }
}
