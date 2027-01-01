package com.offpay.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;

/** Payment currency differs from the sender or receiver account currency. */
public class CurrencyMismatchException extends OffPayException {

    public CurrencyMismatchException(String currency) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "CURRENCY_MISMATCH",
                "Payment currency " + currency + " does not match the accounts involved");
    }
}
