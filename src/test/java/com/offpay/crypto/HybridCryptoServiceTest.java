package com.offpay.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.offpay.exception.CryptoException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HybridCryptoServiceTest {

    private static ServerKeyProvider serverKeys;
    private static HybridCryptoService service;

    private final UUID deviceId = UUID.randomUUID();
    private final UUID idempotencyKey = UUID.randomUUID();
    private final long nonce = 42L;
    private final long ttl = 1_900_000_000_000L;
    private final byte[] payload =
            "{\"amount\":\"10.0000\",\"currency\":\"INR\"}".getBytes(StandardCharsets.UTF_8);

    @BeforeAll
    static void setUp() {
        serverKeys = CryptoTestKeys.ephemeralProvider();
        service = new HybridCryptoService(serverKeys);
    }

    private EncryptedPaymentEnvelope seal() {
        return service.seal(payload, deviceId, idempotencyKey, nonce, ttl, "c2ln", serverKeys.getPublicKey());
    }

    private static String flipBit(String b64, int index) {
        byte[] raw = Base64.getDecoder().decode(b64);
        raw[index < 0 ? raw.length + index : index] ^= 0x01;
        return Base64.getEncoder().encodeToString(raw);
    }

    private static EncryptedPaymentEnvelope with(EncryptedPaymentEnvelope e, String wrapped, String iv, String ct) {
        return new EncryptedPaymentEnvelope(e.envelopeVersion(), e.senderDeviceId(), e.idempotencyKey(), e.nonce(),
                e.ttlExpiresAtEpochMs(), wrapped, iv, ct, e.signatureB64());
    }

    @Test
    void roundTripRestoresPlaintext() {
        EncryptedPaymentEnvelope envelope = seal();

        assertThat(envelope.envelopeVersion()).isEqualTo(1);
        assertThat(Base64.getDecoder().decode(envelope.ivB64())).hasSize(12);
        assertThat(Base64.getDecoder().decode(envelope.wrappedAesKeyB64())).hasSize(256);
        assertThat(Base64.getDecoder().decode(envelope.ciphertextB64())).hasSize(payload.length + 16);
        assertThat(service.open(envelope)).isEqualTo(payload);
    }

    @Test
    void everySealUsesAFreshIvAndSessionKey() {
        EncryptedPaymentEnvelope a = seal();
        EncryptedPaymentEnvelope b = seal();

        assertThat(a.ivB64()).isNotEqualTo(b.ivB64());
        assertThat(a.wrappedAesKeyB64()).isNotEqualTo(b.wrappedAesKeyB64());
        assertThat(a.ciphertextB64()).isNotEqualTo(b.ciphertextB64());
    }

    @Test
    void wrapAndUnwrapReturnsTheSame256BitKey() {
        var key = service.generateSessionKey();

        byte[] wrapped = service.wrapSessionKey(key, serverKeys.getPublicKey());
        var unwrapped = service.unwrapSessionKey(wrapped, serverKeys.getPrivateKey());

        assertThat(key.getEncoded()).hasSize(32);
        assertThat(unwrapped.getEncoded()).isEqualTo(key.getEncoded());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 7, -1}) // first byte, middle byte, last byte (inside the GCM tag)
    void flippingOneCiphertextBitFailsAuthentication(int index) {
        EncryptedPaymentEnvelope e = seal();
        EncryptedPaymentEnvelope tampered = with(e, e.wrappedAesKeyB64(), e.ivB64(), flipBit(e.ciphertextB64(), index));

        assertThatThrownBy(() -> service.open(tampered))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("DECRYPTION_FAILED");
    }

    @Test
    void flippingOneIvBitFailsAuthentication() {
        EncryptedPaymentEnvelope e = seal();
        EncryptedPaymentEnvelope tampered = with(e, e.wrappedAesKeyB64(), flipBit(e.ivB64(), 0), e.ciphertextB64());

        assertThatThrownBy(() -> service.open(tampered))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("DECRYPTION_FAILED");
    }

    @Test
    void alteringBoundMetadataFailsAuthentication() {
        EncryptedPaymentEnvelope e = seal();
        var wrongNonce = new EncryptedPaymentEnvelope(e.envelopeVersion(), e.senderDeviceId(), e.idempotencyKey(),
                e.nonce() + 1, e.ttlExpiresAtEpochMs(), e.wrappedAesKeyB64(), e.ivB64(), e.ciphertextB64(),
                e.signatureB64());
        var wrongTtl = new EncryptedPaymentEnvelope(e.envelopeVersion(), e.senderDeviceId(), e.idempotencyKey(),
                e.nonce(), e.ttlExpiresAtEpochMs() + 1, e.wrappedAesKeyB64(), e.ivB64(), e.ciphertextB64(),
                e.signatureB64());

        assertThatThrownBy(() -> service.open(wrongNonce)).isInstanceOf(CryptoException.class);
        assertThatThrownBy(() -> service.open(wrongTtl)).isInstanceOf(CryptoException.class);
    }

    @Test
    void tamperedWrappedKeyIsRejected() {
        EncryptedPaymentEnvelope e = seal();
        EncryptedPaymentEnvelope tampered = with(e, flipBit(e.wrappedAesKeyB64(), 10), e.ivB64(), e.ciphertextB64());

        assertThatThrownBy(() -> service.open(tampered))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("DECRYPTION_FAILED");
    }

    @Test
    void envelopeSealedForAnotherKeyCannotBeOpened() {
        KeyPair other = CryptoTestKeys.rsa(2048);
        EncryptedPaymentEnvelope e = service.seal(payload, deviceId, idempotencyKey, nonce, ttl, "c2ln",
                other.getPublic());

        assertThatThrownBy(() -> service.open(e)).isInstanceOf(CryptoException.class);
    }

    @Test
    void wrongIvLengthIsRejectedExplicitly() {
        EncryptedPaymentEnvelope e = seal();
        String shortIv = Base64.getEncoder().encodeToString(new byte[8]);
        EncryptedPaymentEnvelope bad = with(e, e.wrappedAesKeyB64(), shortIv, e.ciphertextB64());

        assertThatThrownBy(() -> service.open(bad))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("INVALID_IV_LENGTH");
    }

    @Test
    void malformedBase64AndUnknownVersionAreRejected() {
        EncryptedPaymentEnvelope e = seal();

        assertThatThrownBy(() -> service.open(with(e, e.wrappedAesKeyB64(), e.ivB64(), "***not-base64***")))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("MALFORMED_ENVELOPE");

        var v2 = new EncryptedPaymentEnvelope(2, e.senderDeviceId(), e.idempotencyKey(), e.nonce(),
                e.ttlExpiresAtEpochMs(), e.wrappedAesKeyB64(), e.ivB64(), e.ciphertextB64(), e.signatureB64());
        assertThatThrownBy(() -> service.open(v2))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("UNSUPPORTED_ENVELOPE_VERSION");
    }

    @Test
    void recipientKeysBelow2048BitsAreRefusedForWrapping() {
        KeyPair weak = CryptoTestKeys.rsa(1024);

        assertThatThrownBy(() -> service.wrapSessionKey(service.generateSessionKey(), weak.getPublic()))
                .isInstanceOf(CryptoException.class)
                .extracting("errorCode").isEqualTo("INVALID_PUBLIC_KEY");
    }
}
