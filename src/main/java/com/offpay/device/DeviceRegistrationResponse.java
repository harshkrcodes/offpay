package com.offpay.device;

import com.offpay.domain.enums.KeyAlgorithm;
import java.util.UUID;

public record DeviceRegistrationResponse(
        UUID deviceId,
        UUID accountId,
        KeyAlgorithm keyAlgorithm,
        String publicKeyFingerprintSha256,
        int keySizeBits,
        boolean active,
        long lastSeenNonce,
        boolean created,
        boolean keyRotated) {
}
