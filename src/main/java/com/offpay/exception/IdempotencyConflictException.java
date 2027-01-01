package com.offpay.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;

/** Same idempotency key, different payload (or device): never served from cache. */
public class IdempotencyConflictException extends OffPayException {

    public IdempotencyConflictException(UUID idempotencyKey) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_PAYLOAD_MISMATCH",
                "Idempotency key " + idempotencyKey + " was already used with a different payload");
    }
}
