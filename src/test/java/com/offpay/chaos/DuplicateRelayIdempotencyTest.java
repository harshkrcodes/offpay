package com.offpay.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.RepeatedTest;

class DuplicateRelayIdempotencyTest extends AbstractChaosTest {

    @RepeatedTest(3)
    void twentyCopiesOfOneEnvelopeSettleOnce() throws Exception {
        var sender = fx.sender("5000.00", "1000.00");
        UUID receiver = fx.account("0.00");
        var packet = fx.payment(sender, receiver).build();

        var storm = Storm.fire(20, i -> fx.submit(packet));
        long settled = fx.journalCount(sender.accountId());
        storm.report("Duplicate relay", settled, fx.ledgerSum());

        // A cached replay of the original SETTLED response is also valid idempotency.
        assertThat(storm.outcomes()).containsOnly(Outcome.SETTLED, Outcome.DUPLICATE).contains(Outcome.SETTLED);
        assertThat(settled).isEqualTo(1);
        assertThat(fx.postingCount(sender.accountId())).isEqualTo(2);
        assertThat(fx.balance(receiver)).isEqualByComparingTo("100.00");
        assertThat(fx.lockedCap(sender.accountId())).isEqualByComparingTo("900.00");
        assertThat(fx.ledgerSum()).isEqualByComparingTo("0");
    }
}
