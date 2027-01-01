package com.offpay.device;

import com.offpay.crypto.B64;
import com.offpay.crypto.CanonicalBytes;
import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.crypto.PemUtils;
import com.offpay.crypto.RsaPssSignatures;
import com.offpay.domain.entity.Account;
import com.offpay.domain.entity.RegisteredDevice;
import com.offpay.domain.enums.KeyAlgorithm;
import com.offpay.exception.CryptoException;
import com.offpay.exception.DeviceRegistrationException;
import com.offpay.exception.InvalidSignatureException;
import com.offpay.exception.ResourceNotFoundException;
import com.offpay.repository.AccountRepository;
import com.offpay.repository.RegisteredDeviceRepository;
import java.math.BigInteger;
import java.security.interfaces.RSAPublicKey;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceKeyService {

    static final int MIN_RSA_BITS = 2048;
    static final int MAX_RSA_BITS = 4096;
    private static final BigInteger MIN_PUBLIC_EXPONENT = BigInteger.valueOf(65537);

    private final AccountRepository accountRepository;
    private final RegisteredDeviceRepository deviceRepository;

    // ------------------------------------------------------------------ registration

    /**
     * Registers a device key, or rotates the key of an existing active device of the same account.
     * The stored PEM is re-encoded canonically. {@code last_seen_nonce} is never reset, so rotation
     * cannot be used to replay old nonces.
     */
    @Transactional
    public DeviceRegistrationResponse register(RegisterDeviceRequest request) {
        if (request.keyAlgorithm() != KeyAlgorithm.RSA_2048) {
            throw new CryptoException("UNSUPPORTED_KEY_ALGORITHM", "Only RSA_2048 device keys are supported");
        }
        RSAPublicKey publicKey = PemUtils.parseRsaPublicKey(request.publicKeyPem());
        int bits = publicKey.getModulus().bitLength();
        if (bits < MIN_RSA_BITS) {
            throw new CryptoException("WEAK_KEY",
                    "RSA key must be at least " + MIN_RSA_BITS + " bits (got " + bits + ")");
        }
        if (bits > MAX_RSA_BITS) {
            throw new CryptoException("INVALID_PUBLIC_KEY", "RSA key must not exceed " + MAX_RSA_BITS + " bits");
        }
        if (publicKey.getPublicExponent().compareTo(MIN_PUBLIC_EXPONENT) < 0) {
            throw new CryptoException("WEAK_KEY", "RSA public exponent must be at least 65537");
        }

        Account account = accountRepository.findById(request.accountId())
                .orElseThrow(() -> new ResourceNotFoundException("Account", request.accountId()));
        account.ensureActive();

        String canonicalPem = PemUtils.toPem(publicKey);
        String fingerprint = PemUtils.fingerprintSha256Hex(publicKey);

        Optional<RegisteredDevice> existing = deviceRepository.findByIdForUpdate(request.deviceId());
        if (existing.isEmpty()) {
            RegisteredDevice device = deviceRepository.save(RegisteredDevice.builder()
                    .deviceId(request.deviceId())
                    .account(account)
                    .publicKeyPem(canonicalPem)
                    .keyAlgorithm(KeyAlgorithm.RSA_2048)
                    .build());
            log.info("Registered device {} for account {} (key {})", device.getDeviceId(), account.getId(),
                    fingerprint);
            return response(device, bits, fingerprint, true, false);
        }

        RegisteredDevice device = existing.get();
        if (!device.getAccount().getId().equals(account.getId())) {
            throw new DeviceRegistrationException("Device is already registered to a different account");
        }
        if (!device.isActive()) {
            throw new DeviceRegistrationException("Device has been deactivated and cannot be re-registered");
        }
        boolean rotated = !canonicalPem.equals(device.getPublicKeyPem());
        if (rotated) {
            device.rotateKey(canonicalPem, KeyAlgorithm.RSA_2048);
            log.info("Rotated key of device {} (new key {})", device.getDeviceId(), fingerprint);
        }
        return response(device, bits, fingerprint, false, rotated);
    }

    // ------------------------------------------------------------------ signature verification

    /**
     * Verifies the RSA-PSS signature over {@link CanonicalBytes#signingInput} using the registered,
     * active device key. Throws {@link InvalidSignatureException} (HTTP 401) on any mismatch.
     */
    @Transactional(readOnly = true)
    public void verifyPaymentSignature(UUID senderDeviceId, byte[] canonicalPayload, UUID idempotencyKey,
                                       long nonce, long ttlExpiresAtEpochMs, byte[] signature) {
        RegisteredDevice device = deviceRepository.findByDeviceIdAndActiveTrue(senderDeviceId)
                .orElseThrow(() -> new InvalidSignatureException("Unknown or inactive device"));
        RSAPublicKey publicKey = PemUtils.parseRsaPublicKey(device.getPublicKeyPem());

        byte[] signedInput = CanonicalBytes.signingInput(canonicalPayload, idempotencyKey, nonce,
                ttlExpiresAtEpochMs);
        if (!RsaPssSignatures.verify(publicKey, signedInput, signature)) {
            log.warn("Signature verification failed for device {} (nonce {})", senderDeviceId, nonce);
            throw new InvalidSignatureException("Signature verification failed");
        }
    }

    /** Envelope variant: the plaintext payload comes from {@code HybridCryptoService#open}. */
    @Transactional(readOnly = true)
    public void verifyEnvelopeSignature(EncryptedPaymentEnvelope envelope, byte[] decryptedPayload) {
        byte[] signature = B64.decode("signatureB64", envelope.signatureB64());
        verifyPaymentSignature(envelope.senderDeviceId(), decryptedPayload, envelope.idempotencyKey(),
                envelope.nonce(), envelope.ttlExpiresAtEpochMs(), signature);
    }

    private static DeviceRegistrationResponse response(RegisteredDevice device, int bits, String fingerprint,
                                                       boolean created, boolean rotated) {
        return new DeviceRegistrationResponse(device.getDeviceId(), device.getAccount().getId(),
                device.getKeyAlgorithm(), fingerprint, bits, device.isActive(), device.getLastSeenNonce(),
                created, rotated);
    }
}
