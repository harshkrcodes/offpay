package com.offpay.exception;

import org.springframework.http.HttpStatus;

public class DeviceRegistrationException extends OffPayException {

    public DeviceRegistrationException(String message) {
        super(HttpStatus.CONFLICT, "DEVICE_CONFLICT", message);
    }
}
