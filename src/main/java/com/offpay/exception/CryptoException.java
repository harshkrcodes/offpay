package com.offpay.exception;

import org.springframework.http.HttpStatus;

/**
 * Any cryptographic rejection: malformed key/envelope, failed unwrap, GCM authentication failure.
 * Messages are deliberately generic so responses never act as a decryption oracle.
 */
public class CryptoException extends OffPayException {

    public CryptoException(String errorCode, String message) {
        super(HttpStatus.BAD_REQUEST, errorCode, message);
    }

    public CryptoException(String errorCode, String message, Throwable cause) {
        super(HttpStatus.BAD_REQUEST, errorCode, message, cause);
    }

    protected CryptoException(HttpStatus status, String errorCode, String message) {
        super(status, errorCode, message);
    }
}
