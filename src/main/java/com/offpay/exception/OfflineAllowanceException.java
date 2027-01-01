package com.offpay.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;

public class OfflineAllowanceException extends OffPayException {

    private OfflineAllowanceException(String errorCode, String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, errorCode, message);
    }

    public static OfflineAllowanceException notActive(UUID lockId) {
        return new OfflineAllowanceException("ALLOWANCE_NOT_ACTIVE", "Offline allowance " + lockId + " is not active");
    }

    public static OfflineAllowanceException expired(UUID lockId) {
        return new OfflineAllowanceException("ALLOWANCE_EXPIRED", "Offline allowance " + lockId + " has expired");
    }

    public static OfflineAllowanceException exceeded(UUID lockId) {
        return new OfflineAllowanceException("ALLOWANCE_EXCEEDED",
                "Amount exceeds the remaining offline allowance " + lockId);
    }
}
