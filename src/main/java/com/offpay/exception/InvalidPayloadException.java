package com.offpay.exception;

import org.springframework.http.HttpStatus;

/** The decrypted payment payload is malformed or inconsistent with the registered device. */
public class InvalidPayloadException extends OffPayException {

    public InvalidPayloadException(String errorCode, String message) {
        super(HttpStatus.BAD_REQUEST, errorCode, message);
    }
}
