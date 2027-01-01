package com.offpay.allowance;

import com.offpay.domain.enums.AllowanceStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OfflineAllowanceResponse(
        UUID lockId,
        UUID accountId,
        UUID deviceId,
        BigDecimal allocatedAmount,
        BigDecimal remainingAmount,
        String currency,
        Instant expiresAt,
        AllowanceStatus status,
        UUID journalId,
        BigDecimal availableBalanceAfter,
        BigDecimal offlineLockedCapAfter) {
}
