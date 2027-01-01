package com.offpay.integration;

import com.offpay.crypto.EncryptedPaymentEnvelope;

/** Phase 4's only view of the Phase 3 settlement and idempotency code. */
public interface SettlementGateway {

    enum Status { SETTLED, DUPLICATE, REJECTED }

    enum Rejection { NONE, INVALID_SIGNATURE, DECRYPTION_FAILED, REPLAY, TTL_EXPIRED }

    record Outcome(Status status, String transactionId, Rejection rejection, String detail) { }

    /** Domain rejections are returned. Infrastructure failures are thrown so the caller can retry. */
    Outcome settle(EncryptedPaymentEnvelope envelope, String deliveryMode);

    /** Creates a QUARANTINED idempotency record. Never overwrites an existing one. */
    void markQuarantined(EncryptedPaymentEnvelope envelope);
}
