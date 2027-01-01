package com.offpay.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;

public class DuplicateIdempotencyException extends OffPayException {

    public DuplicateIdempotencyException(UUID idempotencyKey) {
        super(HttpStatus.CONFLICT, "DUPLICATE_IDEMPOTENCY_KEY",
                "Idempotency key " + idempotencyKey + " has already been used");
    }
}
