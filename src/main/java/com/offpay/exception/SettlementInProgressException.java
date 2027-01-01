package com.offpay.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;

/** Another request holds this idempotency key in PROCESSING state. */
public class SettlementInProgressException extends OffPayException {

    public SettlementInProgressException(UUID idempotencyKey) {
        super(HttpStatus.CONFLICT, "SETTLEMENT_IN_PROGRESS",
                "Settlement for idempotency key " + idempotencyKey + " is still being processed; retry shortly");
    }
}
