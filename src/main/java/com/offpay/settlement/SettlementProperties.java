package com.offpay.settlement;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "offpay.settlement")
public record SettlementProperties(
        @DefaultValue("P7D") Duration idempotencyRetention,
        @DefaultValue("10080") long maxAllowanceTtlMinutes) {
}
