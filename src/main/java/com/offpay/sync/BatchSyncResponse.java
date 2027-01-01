package com.offpay.sync;

import java.util.List;
import java.util.UUID;

public record BatchSyncResponse(int settledCount, int duplicateCount, int quarantinedCount,
                                int failedCount, List<ItemResult> items) {

    public enum ItemStatus { SETTLED, DUPLICATE, QUARANTINED, FAILED_RETRYABLE }

    public record ItemResult(long localSeqNo, String idempotencyKey, ItemStatus status,
                             String reason, String transactionId, UUID quarantineId) { }
}
