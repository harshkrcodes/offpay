package com.offpay.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;

public class DuplicateNonceException extends OffPayException {

    public DuplicateNonceException(UUID deviceId, long nonce) {
        super(HttpStatus.CONFLICT, "DUPLICATE_NONCE",
                "Nonce " + nonce + " for device " + deviceId + " was already used or is stale");
    }
}
