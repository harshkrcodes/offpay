package com.offpay.exception;

import java.math.BigDecimal;
import java.util.UUID;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class InsufficientFundsException extends OffPayException {

    private final UUID accountId;
    private final BigDecimal requested;
    private final BigDecimal available;

    public InsufficientFundsException(UUID accountId, BigDecimal requested, BigDecimal available) {
        // Balances are deliberately kept out of the client-facing message.
        super(HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS", "Insufficient funds for the requested amount");
        this.accountId = accountId;
        this.requested = requested;
        this.available = available;
    }
}
