package com.offpay.allowance;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.UUID;

public record LockOfflineAllowanceRequest(
        @NotNull UUID accountId,
        @NotNull UUID deviceId,
        @NotNull @DecimalMin("0.0001") @Digits(integer = 15, fraction = 4) BigDecimal amount,
        @NotNull @Positive Integer ttlMinutes) {
}
