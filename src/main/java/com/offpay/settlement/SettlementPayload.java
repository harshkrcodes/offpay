package com.offpay.settlement;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.UUID;

/** Decrypted plaintext of an {@code EncryptedPaymentEnvelope}: the signed canonical payment JSON. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SettlementPayload(
        UUID senderAccountId,
        UUID receiverAccountId,
        BigDecimal amount,
        String currency) {
}
