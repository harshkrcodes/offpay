package com.offpay.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReplayAndTtlChaosTest extends AbstractChaosTest {

    @Test
    void expiredEnvelopeNeverMovesMoney() {
        var sender = fx.sender("5000.00", "1000.00");
        UUID receiver = fx.account("0.00");
        var before = fx.balance(sender.accountId());

        var outcome = fx.submit(fx.payment(sender, receiver).ttl(Duration.ofMinutes(-1)).build());

        assertThat(outcome).isIn(Outcome.EXPIRED, Outcome.REJECTED);
        assertThat(fx.balance(sender.accountId())).isEqualByComparingTo(before);
        assertThat(fx.balance(receiver)).isEqualByComparingTo("0");
        assertThat(fx.lockedCap(sender.accountId())).isEqualByComparingTo("1000.00");
        assertThat(fx.journalCount(sender.accountId())).isZero();
    }

    @ParameterizedTest
    @ValueSource(longs = {4, 5})
    void staleNonceWithFreshIdempotencyKeyIsRejected(long replayNonce) {
        var sender = fx.sender("5000.00", "1000.00");
        UUID receiver = fx.account("0.00");
        assertThat(fx.submit(fx.payment(sender, receiver).nonce(5).build())).isEqualTo(Outcome.SETTLED);
        var senderAfterFirst = fx.balance(sender.accountId());

        var outcome = fx.submit(fx.payment(sender, receiver).nonce(replayNonce).build());

        assertThat(outcome).isIn(Outcome.STALE_NONCE, Outcome.REJECTED);
        assertThat(fx.balance(sender.accountId())).isEqualByComparingTo(senderAfterFirst);
        assertThat(fx.balance(receiver)).isEqualByComparingTo("100.00");
        assertThat(fx.lockedCap(sender.accountId())).isEqualByComparingTo("900.00");
        assertThat(fx.journalCount(sender.accountId())).isEqualTo(1);
    }
}
