package com.offpay.relay;

import java.util.UUID;

/** Carries no balances, amounts or account data: the relay peer is untrusted. */
public record RelayReceiptResponse(String status, String idempotencyKey,
                                   String transactionId, UUID quarantineId) { }
