package com.offpay.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ConcurrentDoubleSpendTest extends AbstractChaosTest {

    @Test
    void fiftyConcurrentPaymentsCannotOverspendAllowance() throws Exception {
        fx.forbidNegativeCap();
        var sender = fx.sender("5000.00", "1000.00");
        UUID receiver = fx.account("0.00");
        var packets = IntStream.rangeClosed(1, 50)
                .mapToObj(n -> fx.payment(sender, receiver).nonce(n).build())
                .toList();

        var storm = Storm.fire(50, i -> fx.submit(packets.get(i)));
        long settled = fx.journalCount(sender.accountId());
        storm.report("Double spend", settled, fx.ledgerSum());

        // Monotonic nonces mean a late, lower nonce is rightly refused, so fewer than 10 may settle.
        assertThat(storm.outcomes()).containsOnly(Outcome.SETTLED, Outcome.INSUFFICIENT,
                Outcome.STALE_NONCE, Outcome.REJECTED).contains(Outcome.SETTLED);
        assertThat(settled).isBetween(1L, 10L).isEqualTo(storm.count(Outcome.SETTLED));

        // Drain the rest in nonce order: the total must stop at exactly 10.
        for (long n = 51; n <= 51 + (10 - settled); n++) {
            var expected = fx.journalCount(sender.accountId()) < 10 ? Outcome.SETTLED : Outcome.INSUFFICIENT;
            assertThat(fx.submit(fx.payment(sender, receiver).nonce(n).build())).isEqualTo(expected);
        }

        assertThat(fx.journalCount(sender.accountId())).isEqualTo(10);
        assertThat(fx.lockedCap(sender.accountId())).isEqualByComparingTo("0");
        assertThat(fx.balance(receiver)).isEqualByComparingTo("1000.00");
        assertThat(fx.postingCount(sender.accountId())).isEqualTo(20);
        assertThat(fx.unbalancedJournals()).isZero();
        assertThat(fx.ledgerSum()).isEqualByComparingTo("0");
    }
}
