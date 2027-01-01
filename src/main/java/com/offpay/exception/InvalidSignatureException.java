package com.offpay.exception;

import org.springframework.http.HttpStatus;

/** The RSA-PSS signature does not verify against the registered device key (HTTP 401). */
public class InvalidSignatureException extends CryptoException {

    public InvalidSignatureException(String message) {
        super(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE", message);
    }
}
