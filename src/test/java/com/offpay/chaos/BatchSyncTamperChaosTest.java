package com.offpay.chaos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockingDetails;

import com.offpay.service.AuditArchiveService;   // ALIGN
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class BatchSyncTamperChaosTest extends AbstractChaosTest {

    @MockitoBean
    AuditArchiveService auditArchive;

    @Test
    void tamperedPacketIsIsolatedFromOutOfOrderBatch() {
        var sender = fx.sender("5000.00", "1000.00");
        UUID receiver = fx.account("0.00");

        var p1 = fx.payment(sender, receiver).nonce(1).build();
        var p2 = fx.payment(sender, receiver).nonce(2).after(p1).build();
        var p3 = fx.payment(sender, receiver).nonce(3).after(p2).tamperAmount("900.00").build();
        // p4 links to p3's declared hash, so the link holds while p3's content does not.
        var p4 = fx.payment(sender, receiver).nonce(4).after(p3).build();

        fx.sync(List.of(p3, p1, p4, p2));

        assertThat(fx.journalCount(sender.accountId())).isEqualTo(3);
        assertThat(fx.quarantineCount(sender.accountId())).isEqualTo(1);
        assertThat(fx.balance(receiver)).isEqualByComparingTo("300.00");
        assertThat(fx.lockedCap(sender.accountId())).isEqualByComparingTo("700.00");
        assertThat(fx.postingCount(sender.accountId())).isEqualTo(6);
        assertThat(fx.unbalancedJournals()).isZero();
        // Independent of the method name: exactly one call reached the archive.
        assertThat(mockingDetails(auditArchive).getInvocations()).hasSize(1);
    }
}
