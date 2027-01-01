package com.offpay.crypto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Transport form of an offline payment. {@code signatureB64} is an RSA-PSS signature, by the sender
 * device key, over {@link CanonicalBytes#signingInput} of the plaintext payload; the metadata fields
 * are additionally bound to the ciphertext as GCM additional authenticated data.
 */
public record EncryptedPaymentEnvelope(
        @Positive int envelopeVersion,
        @NotNull UUID senderDeviceId,
        @NotNull UUID idempotencyKey,
        @Positive long nonce,
        @Positive long ttlExpiresAtEpochMs,
        @NotBlank @Size(max = 512) String wrappedAesKeyB64,
        @NotBlank @Size(max = 32) String ivB64,
        @NotBlank @Size(max = 360_000) String ciphertextB64,
        @NotBlank @Size(max = 512) String signatureB64) {
}
