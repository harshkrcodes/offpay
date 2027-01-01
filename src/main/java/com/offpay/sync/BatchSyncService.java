package com.offpay.sync;

import com.offpay.integration.SettlementGateway;
import com.offpay.quarantine.QuarantineReason;
import com.offpay.quarantine.QuarantineService;
import com.offpay.relay.EnvelopeValidator;
import com.offpay.sync.BatchSyncResponse.ItemResult;
import com.offpay.sync.BatchSyncResponse.ItemStatus;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

// Not @Transactional: each packet commits or rolls back independently.
@Service
public class BatchSyncService {

    private static final Logger log = LoggerFactory.getLogger(BatchSyncService.class);

    private final SettlementGateway settlement;
    private final QuarantineService quarantine;

    public BatchSyncService(SettlementGateway settlement, QuarantineService quarantine) {
        this.settlement = settlement;
        this.quarantine = quarantine;
    }

    public BatchSyncResponse sync(List<SyncPacketItem> items) {
        List<SyncPacketItem> sorted = new ArrayList<>(items);
        sorted.removeIf(Objects::isNull);
        sorted.sort(Comparator.comparing(BatchSyncService::sender)
                .thenComparingLong(SyncPacketItem::localSeqNo)
                .thenComparingLong(i -> i.envelope() == null ? 0L : nonce(i)));

        Map<String, SyncPacketItem> previousBySender = new HashMap<>();
        List<ItemResult> results = new ArrayList<>();
        for (SyncPacketItem item : sorted) {
            SyncPacketItem previous = previousBySender.put(sender(item), item);
            try {
                results.add(process(item, previous));
            } catch (RuntimeException e) {
                log.error("Packet seq {} failed, client should retry", item.localSeqNo(), e);
                results.add(new ItemResult(item.localSeqNo(), key(item),
                        ItemStatus.FAILED_RETRYABLE, "INTERNAL_ERROR", null, null));
            }
        }
        return new BatchSyncResponse(count(results, ItemStatus.SETTLED),
                count(results, ItemStatus.DUPLICATE), count(results, ItemStatus.QUARANTINED),
                count(results, ItemStatus.FAILED_RETRYABLE), results);
    }

    private ItemResult process(SyncPacketItem item, SyncPacketItem previous) {
        Optional<QuarantineReason> problem = EnvelopeValidator.check(item.envelope())
                .or(() -> checkChain(item, previous));
        if (problem.isPresent()) {
            return isolate(item, problem.get(), "Rejected during batch verification");
        }
        SettlementGateway.Outcome outcome = settlement.settle(item.envelope(), "BATCH_SYNC");
        return switch (outcome.status()) {
            case SETTLED -> result(item, ItemStatus.SETTLED, outcome.transactionId());
            case DUPLICATE -> result(item, ItemStatus.DUPLICATE, outcome.transactionId());
            case REJECTED -> isolate(item,
                    QuarantineReason.valueOf(outcome.rejection().name()), outcome.detail());
        };
    }

    private Optional<QuarantineReason> checkChain(SyncPacketItem item, SyncPacketItem previous) {
        String expected = HashChain.compute(item.envelope(), item.localSeqNo(), item.prevTxHash());
        if (!expected.equals(item.txHash())) {
            return Optional.of(QuarantineReason.HASH_MISMATCH);
        }
        // The first record per sender anchors the chain for this batch.
        if (previous == null) {
            return Optional.empty();
        }
        // An exact resend goes on to settlement's idempotency guard.
        if (item.localSeqNo() == previous.localSeqNo()
                && item.txHash().equals(previous.txHash())) {
            return Optional.empty();
        }
        if (item.localSeqNo() != previous.localSeqNo() + 1) {
            return Optional.of(QuarantineReason.SEQUENCE_GAP);
        }
        return Objects.equals(item.prevTxHash(), previous.txHash())
                ? Optional.empty() : Optional.of(QuarantineReason.BROKEN_CHAIN);
    }

    private ItemResult isolate(SyncPacketItem item, QuarantineReason reason, String detail) {
        Map<String, String> context = new HashMap<>();
        context.put("localSeqNo", String.valueOf(item.localSeqNo()));
        context.put("prevTxHash", item.prevTxHash());
        context.put("txHash", item.txHash());
        UUID id = quarantine.quarantine(item.envelope(), reason, detail, context).id();
        // Only for failures that do not imply the packet bytes are forged or damaged.
        if (reason == QuarantineReason.TTL_EXPIRED || reason == QuarantineReason.SEQUENCE_GAP
                || reason == QuarantineReason.BROKEN_CHAIN) {
            settlement.markQuarantined(item.envelope());
        }
        return new ItemResult(item.localSeqNo(), key(item), ItemStatus.QUARANTINED,
                reason.name(), null, id);
    }

    private static ItemResult result(SyncPacketItem item, ItemStatus status, String txId) {
        return new ItemResult(item.localSeqNo(), key(item), status, null, txId, null);
    }

    private static int count(List<ItemResult> results, ItemStatus status) {
        return (int) results.stream().filter(r -> r.status() == status).count();
    }

    private static String sender(SyncPacketItem item) {
        return item.envelope() == null ? "" : String.valueOf(item.envelope().senderDeviceId());
    }

    private static long nonce(SyncPacketItem item) {
        try {
            return Long.parseLong(String.valueOf(item.envelope().nonce()));
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE; // settlement or validation decides its fate
        }
    }

    private static String key(SyncPacketItem item) {
        return item.envelope() == null ? null : String.valueOf(item.envelope().idempotencyKey());
    }
}
