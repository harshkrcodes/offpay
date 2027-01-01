package com.offpay.relay;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.quarantine.QuarantineReason;
import java.util.Base64;
import java.util.Optional;

public final class EnvelopeValidator {

    private EnvelopeValidator() { }

    public static Optional<QuarantineReason> check(EncryptedPaymentEnvelope e) {
        if (e == null || blank(e.envelopeVersion()) || blank(e.senderDeviceId())
                || blank(e.idempotencyKey()) || blank(e.nonce())
                || !base64(e.wrappedAesKeyB64()) || !base64(e.ivB64())
                || !base64(e.ciphertextB64()) || !base64(e.signatureB64())) {
            return Optional.of(QuarantineReason.MALFORMED);
        }
        if (e.ttlExpiresAtEpochMs() <= System.currentTimeMillis()) {
            return Optional.of(QuarantineReason.TTL_EXPIRED);
        }
        return Optional.empty();
    }

    private static boolean blank(Object value) {
        return value == null || value.toString().isBlank();
    }

    private static boolean base64(String value) {
        if (blank(value)) {
            return false;
        }
        try {
            Base64.getDecoder().decode(value);
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
