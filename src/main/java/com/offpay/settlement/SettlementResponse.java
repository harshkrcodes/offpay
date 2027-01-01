package com.offpay.settlement;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record SettlementResponse(
        String status,
        UUID journalId,
        UUID idempotencyKey,
        UUID senderDeviceId,
        UUID senderAccountId,
        UUID receiverAccountId,
        BigDecimal amount,
        String currency,
        long nonce,
        Instant settledAt,
        boolean replayed) {

    public static final String SETTLED = "SETTLED";

    public SettlementResponse asReplay() {
        return new SettlementResponse(status, journalId, idempotencyKey, senderDeviceId, senderAccountId,
                receiverAccountId, amount, currency, nonce, settledAt, true);
    }
}
