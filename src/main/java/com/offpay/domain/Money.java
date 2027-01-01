package com.offpay.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Monetary helpers aligned with NUMERIC(19,4) columns. */
public final class Money {

    public static final int SCALE = 4;

    private Money() {
    }

    public static void requirePositive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero");
        }
        if (amount.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException("Amount supports at most " + SCALE + " decimal places");
        }
    }

    public static BigDecimal normalize(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.UNNECESSARY);
    }
}
