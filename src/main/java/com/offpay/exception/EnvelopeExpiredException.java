package com.offpay.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;

/** The envelope TTL has elapsed; the sender must create and sign a fresh payment. */
public class EnvelopeExpiredException extends OffPayException {

    public EnvelopeExpiredException(long ttlExpiresAtEpochMs) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "ENVELOPE_EXPIRED",
                "Payment envelope expired at epoch-ms " + ttlExpiresAtEpochMs);
    }
}
