package com.offpay.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;

public class InvalidAccountStateException extends OffPayException {

    public InvalidAccountStateException(UUID accountId, String status) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "ACCOUNT_NOT_ACTIVE",
                "Account " + accountId + " is not active (status=" + status + ")");
    }
}
