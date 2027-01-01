package com.offpay.settlement;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ExecuteSettlementRequest(
        @NotNull @Valid EncryptedPaymentEnvelope envelope,
        @Size(max = 128) String relayPeerId,
        DeliveryMode deliveryMode) {

    public DeliveryMode effectiveDeliveryMode() {
        return deliveryMode == null ? DeliveryMode.DIRECT : deliveryMode;
    }
}
