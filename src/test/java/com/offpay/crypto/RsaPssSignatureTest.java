package com.offpay.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.offpay.device.DeviceKeyService;
import com.offpay.domain.entity.Account;
import com.offpay.domain.entity.RegisteredDevice;
import com.offpay.domain.enums.KeyAlgorithm;
import com.offpay.exception.InvalidSignatureException;
import com.offpay.repository.AccountRepository;
import com.offpay.repository.RegisteredDeviceRepository;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RsaPssSignatureTest {

    private static KeyPair deviceKeys;
    private static KeyPair attackerKeys;

    private final RegisteredDeviceRepository deviceRepository = mock(RegisteredDeviceRepository.class);
    private final AccountRepository accountRepository = mock(AccountRepository.class);
    private DeviceKeyService service;

    private final UUID deviceId = UUID.randomUUID();
    private final UUID idempotencyKey = UUID.randomUUID();
    private final long nonce = 7L;
    private final long ttl = 1_900_000_000_000L;
    private final byte[] payload = "{\"amount\":\"25.5000\"}".getBytes(StandardCharsets.UTF_8);

    @BeforeAll
    static void keys() {
        deviceKeys = CryptoTestKeys.rsa(2048);
        attackerKeys = CryptoTestKeys.rsa(2048);
    }

    @BeforeEach
    void setUp() {
        service = new DeviceKeyService(accountRepository, deviceRepository);
        RegisteredDevice device = RegisteredDevice.builder()
                .deviceId(deviceId)
                .account(Account.builder().id(UUID.randomUUID()).handle("alice").currency("INR").build())
                .publicKeyPem(CryptoTestKeys.publicPem(deviceKeys))
                .keyAlgorithm(KeyAlgorithm.RSA_2048)
                .build();
        when(deviceRepository.findByDeviceIdAndActiveTrue(deviceId)).thenReturn(Optional.of(device));
    }

    private byte[] sign(byte[] body, UUID key, long n, long expiry) {
        return RsaPssSignatures.sign(deviceKeys.getPrivate(), CanonicalBytes.signingInput(body, key, n, expiry));
    }

    @Test
    void signatureOverPayloadIdempotencyKeyNonceAndTtlVerifies() {
        byte[] signature = sign(payload, idempotencyKey, nonce, ttl);

        service.verifyPaymentSignature(deviceId, payload, idempotencyKey, nonce, ttl, signature);
    }

    @Test
    void pssParametersMatchTheSpecification() {
        var spec = RsaPssSignatures.parameterSpec();

        assertThat(spec.getDigestAlgorithm()).isEqualTo("SHA-256");
        assertThat(spec.getMGFAlgorithm()).isEqualTo("MGF1");
        assertThat(spec.getSaltLength()).isEqualTo(32);
        assertThat(spec.getTrailerField()).isEqualTo(1);
    }

    @Test
    void pssIsRandomisedButAlwaysVerifies() {
        byte[] input = CanonicalBytes.signingInput(payload, idempotencyKey, nonce, ttl);
        byte[] a = RsaPssSignatures.sign(deviceKeys.getPrivate(), input);
        byte[] b = RsaPssSignatures.sign(deviceKeys.getPrivate(), input);

        assertThat(a).isNotEqualTo(b);
        assertThat(RsaPssSignatures.verify(deviceKeys.getPublic(), input, a)).isTrue();
        assertThat(RsaPssSignatures.verify(deviceKeys.getPublic(), input, b)).isTrue();
    }

    @Test
    void alteredPayloadFailsVerification() {
        byte[] signature = sign(payload, idempotencyKey, nonce, ttl);
        byte[] altered = "{\"amount\":\"2500.5000\"}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> service.verifyPaymentSignature(deviceId, altered, idempotencyKey, nonce, ttl,
                signature)).isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void alteredNonceFailsVerification() {
        byte[] signature = sign(payload, idempotencyKey, nonce, ttl);

        assertThatThrownBy(() -> service.verifyPaymentSignature(deviceId, payload, idempotencyKey, nonce + 1, ttl,
                signature)).isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void alteredIdempotencyKeyOrTtlFailsVerification() {
        byte[] signature = sign(payload, idempotencyKey, nonce, ttl);

        assertThatThrownBy(() -> service.verifyPaymentSignature(deviceId, payload, UUID.randomUUID(), nonce, ttl,
                signature)).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> service.verifyPaymentSignature(deviceId, payload, idempotencyKey, nonce, ttl + 1,
                signature)).isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void signatureFromAnotherKeyOrCorruptedSignatureFails() {
        byte[] forged = RsaPssSignatures.sign(attackerKeys.getPrivate(),
                CanonicalBytes.signingInput(payload, idempotencyKey, nonce, ttl));
        byte[] corrupted = sign(payload, idempotencyKey, nonce, ttl);
        corrupted[0] ^= 0x01;

        assertThatThrownBy(() -> service.verifyPaymentSignature(deviceId, payload, idempotencyKey, nonce, ttl,
                forged)).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> service.verifyPaymentSignature(deviceId, payload, idempotencyKey, nonce, ttl,
                corrupted)).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> service.verifyPaymentSignature(deviceId, payload, idempotencyKey, nonce, ttl,
                new byte[10])).isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void unknownOrInactiveDeviceIsRejected() {
        UUID other = UUID.randomUUID();
        when(deviceRepository.findByDeviceIdAndActiveTrue(other)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.verifyPaymentSignature(other, payload, idempotencyKey, nonce, ttl,
                new byte[256])).isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void envelopeEndToEndEncryptThenVerify() {
        ServerKeyProvider serverKeys = CryptoTestKeys.ephemeralProvider();
        HybridCryptoService crypto = new HybridCryptoService(serverKeys);
        byte[] signature = sign(payload, idempotencyKey, nonce, ttl);

        EncryptedPaymentEnvelope envelope = crypto.seal(payload, deviceId, idempotencyKey, nonce, ttl,
                B64.encode(signature), serverKeys.getPublicKey());
        byte[] opened = crypto.open(envelope);
        service.verifyEnvelopeSignature(envelope, opened);

        assertThat(opened).isEqualTo(payload);
        assertThat(PayloadHasher.sha256Hex(opened)).matches("^[0-9a-f]{64}$");
    }
}
