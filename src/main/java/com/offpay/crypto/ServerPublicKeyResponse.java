package com.offpay.crypto;

public record ServerPublicKeyResponse(
        String publicKeyPem,
        String fingerprintSha256,
        String algorithm,
        int keySizeBits,
        String keyWrapAlgorithm,
        String payloadAlgorithm,
        boolean ephemeral) {
}
