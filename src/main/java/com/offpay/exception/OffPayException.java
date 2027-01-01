package com.offpay.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/** Base class for all expected, client-facing domain failures. */
@Getter
public abstract class OffPayException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    protected OffPayException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    protected OffPayException(HttpStatus status, String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.errorCode = errorCode;
    }
}
