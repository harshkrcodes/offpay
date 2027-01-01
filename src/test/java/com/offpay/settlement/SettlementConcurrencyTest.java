package com.offpay.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.domain.enums.TxType;
import com.offpay.exception.DuplicateNonceException;
import com.offpay.exception.OfflineAllowanceException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Races many threads through {@link SettlementService#execute} against the in-memory database model
 * (row locks held until "commit", atomic idempotency claim). This proves the service logic is race-safe
 * given PostgreSQL's locking semantics; it does not replace an integration test on a real database.
 */
@Timeout(60)
class SettlementConcurrencyTest {

    private SettlementTestWorld world;

    @BeforeEach
    void setUp() {
        world = new SettlementTestWorld();
        world.lockAllowance("100", 60);
    }

    /** Starts all tasks behind a latch so they hit the service at the same moment. */
    private <T> List<Object> race(int threads, List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (Callable<T> task : tasks) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    return (Object) task.call();
                } catch (Exception e) {
                    return e;
                } finally {
                    world.endTransaction(); // commit / rollback: release row locks
                }
            }));
        }
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        List<Object> outcomes = new ArrayList<>();
        for (Future<Object> future : futures) {
            try {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            } catch (ExecutionException e) {
                throw new AssertionError("Worker crashed", e.getCause());
            }
        }
        pool.shutdownNow();
        return outcomes;
    }

    @Test
    void concurrentDuplicateSubmissionsSettleExactlyOnce() throws Exception {
        UUID key = UUID.randomUUID();
        EncryptedPaymentEnvelope envelope = world.envelope(key, 1, "30");
        int threads = 12;
        List<Callable<SettlementResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> world.settlementService.execute(new ExecuteSettlementRequest(envelope, null, null)));
        }

        List<Object> outcomes = race(threads, tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o).isInstanceOf(SettlementResponse.class));
        List<SettlementResponse> responses = outcomes.stream().map(SettlementResponse.class::cast).toList();
        assertThat(responses.stream().filter(r -> !r.replayed())).hasSize(1);
        assertThat(responses.stream().filter(SettlementResponse::replayed)).hasSize(threads - 1);
        assertThat(responses.stream().map(SettlementResponse::journalId).distinct()).hasSize(1);

        assertThat(world.journalsOfType(TxType.P2P_SETTLEMENT)).hasSize(1);
        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo("30");
        assertThat(world.allowance().getRemainingAmount()).isEqualByComparingTo("70");
        assertThat(world.sender.getOfflineLockedCap()).isEqualByComparingTo("70");
        assertThat(world.netSignedDelta()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void concurrentDistinctPaymentsCanNeverOverspendTheAllowance() throws Exception {
        int threads = 8; // 8 x 30 = 240 requested against a 100 allowance: at most 3 can ever settle
        List<Callable<SettlementResponse>> tasks = new ArrayList<>();
        for (int i = 1; i <= threads; i++) {
            EncryptedPaymentEnvelope envelope = world.envelope(UUID.randomUUID(), i, "30");
            tasks.add(() -> world.settlementService.execute(new ExecuteSettlementRequest(envelope, null, null)));
        }

        List<Object> outcomes = race(threads, tasks);

        long settled = outcomes.stream().filter(o -> o instanceof SettlementResponse).count();
        // Everything else must be a deterministic business rejection (stale nonce or allowance exhausted).
        assertThat(outcomes.stream().filter(o -> !(o instanceof SettlementResponse)))
                .allSatisfy(o -> assertThat(o).isInstanceOfAny(DuplicateNonceException.class,
                        OfflineAllowanceException.class));
        assertThat(settled).isBetween(1L, 3L);

        BigDecimal spent = new BigDecimal("30").multiply(BigDecimal.valueOf(settled));
        assertThat(world.receiver.getAvailableBalance()).isEqualByComparingTo(spent);
        assertThat(world.allowance().getRemainingAmount()).isEqualByComparingTo(new BigDecimal("100").subtract(spent));
        assertThat(world.sender.getOfflineLockedCap()).isEqualByComparingTo(world.allowance().getRemainingAmount());
        assertThat(world.escrow().getAvailableBalance()).isEqualByComparingTo(world.allowance().getRemainingAmount());
        assertThat(world.journalsOfType(TxType.P2P_SETTLEMENT)).hasSize((int) settled);

        // Money is conserved and the ledger nets to zero.
        BigDecimal total = world.sender.getAvailableBalance().add(world.receiver.getAvailableBalance())
                .add(world.escrow().getAvailableBalance()).add(BigDecimal.ZERO);
        assertThat(total).isEqualByComparingTo("1000");
        assertThat(world.netSignedDelta()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(world.allowance().getRemainingAmount().signum()).isGreaterThanOrEqualTo(0);
    }
}
