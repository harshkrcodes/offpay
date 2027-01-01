package com.offpay.relay;

import com.offpay.crypto.EncryptedPaymentEnvelope;

public record RelayPacketRequest(EncryptedPaymentEnvelope envelope, String relayPeerId) { }
