package com.offpay.crypto;

import com.offpay.exception.CryptoException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.RSAKey;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.NoSuchPaddingException;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * AES-256-GCM for payloads, RSA-2048 OAEP (SHA-256 / MGF1-SHA-256) for wrapping the session key.
 *
 * <p>Decryption failures all surface as the same generic {@code DECRYPTION_FAILED} error so the
 * API cannot be used as a padding/auth-tag oracle.
 */
@Service
public class HybridCryptoService {

    public static final int ENVELOPE_VERSION = 1;
    public static final int AES_KEY_BYTES = 32;
    public static final int GCM_IV_BYTES = 12;
    public static final int GCM_TAG_BITS = 128;

    private static final int GCM_TAG_BYTES = GCM_TAG_BITS / 8;
    private static final int MAX_CIPHERTEXT_BYTES = 256 * 1024;
    private static final int MIN_RSA_BITS = 2048;
    private static final String RSA_OAEP_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String GENERIC_DECRYPT_MESSAGE = "Unable to decrypt the envelope";

    private final ServerKeyProvider serverKeyProvider;
    private final SecureRandom secureRandom = new SecureRandom();

    public HybridCryptoService(ServerKeyProvider serverKeyProvider) {
        this.serverKeyProvider = serverKeyProvider;
    }

    /** Result of an AES-GCM encryption; {@code ciphertext} is ciphertext || 16-byte tag. */
    public record AesGcmResult(byte[] iv, byte[] ciphertext) {
    }

    // ------------------------------------------------------------------ envelope level

    /** Opens an envelope with the server private key and returns the plaintext payload bytes. */
    public byte[] open(EncryptedPaymentEnvelope envelope) {
        return open(envelope, serverKeyProvider.getPrivateKey());
    }

    public byte[] open(EncryptedPaymentEnvelope envelope, PrivateKey recipientPrivateKey) {
        if (envelope == null) {
            throw new CryptoException("MALFORMED_ENVELOPE", "Envelope is missing");
        }
        if (envelope.envelopeVersion() != ENVELOPE_VERSION) {
            throw new CryptoException("UNSUPPORTED_ENVELOPE_VERSION",
                    "Unsupported envelope version " + envelope.envelopeVersion());
        }
        if (envelope.senderDeviceId() == null || envelope.idempotencyKey() == null) {
            throw new CryptoException("MALFORMED_ENVELOPE", "Envelope metadata is incomplete");
        }
        byte[] wrappedKey = B64.decode("wrappedAesKeyB64", envelope.wrappedAesKeyB64());
        byte[] iv = B64.decode("ivB64", envelope.ivB64());
        byte[] ciphertext = B64.decode("ciphertextB64", envelope.ciphertextB64());
        requireIvLength(iv);
        if (ciphertext.length > MAX_CIPHERTEXT_BYTES) {
            throw new CryptoException("MALFORMED_ENVELOPE", "Ciphertext exceeds the maximum allowed size");
        }

        byte[] aad = CanonicalBytes.gcmAad(envelope.envelopeVersion(), envelope.senderDeviceId(),
                envelope.idempotencyKey(), envelope.nonce(), envelope.ttlExpiresAtEpochMs());
        SecretKey sessionKey = unwrapSessionKey(wrappedKey, recipientPrivateKey);
        return aesGcmDecrypt(sessionKey, iv, ciphertext, aad);
    }

    /**
     * Builds an envelope: fresh AES-256 key, fresh 96-bit IV, payload encrypted with metadata as AAD,
     * session key wrapped for {@code recipientPublicKey}. Used by simulators, tests and future responses.
     *
     * @param signatureB64 Base64 RSA-PSS signature over {@link CanonicalBytes#signingInput}
     */
    public EncryptedPaymentEnvelope seal(byte[] payload, UUID senderDeviceId, UUID idempotencyKey, long nonce,
                                         long ttlExpiresAtEpochMs, String signatureB64,
                                         PublicKey recipientPublicKey) {
        byte[] aad = CanonicalBytes.gcmAad(ENVELOPE_VERSION, senderDeviceId, idempotencyKey, nonce,
                ttlExpiresAtEpochMs);
        SecretKey sessionKey = generateSessionKey();
        AesGcmResult encrypted = aesGcmEncrypt(sessionKey, payload, aad);
        byte[] wrapped = wrapSessionKey(sessionKey, recipientPublicKey);
        return new EncryptedPaymentEnvelope(ENVELOPE_VERSION, senderDeviceId, idempotencyKey, nonce,
                ttlExpiresAtEpochMs, B64.encode(wrapped), B64.encode(encrypted.iv()),
                B64.encode(encrypted.ciphertext()), signatureB64);
    }

    // ------------------------------------------------------------------ AES-256-GCM

    public SecretKey generateSessionKey() {
        byte[] raw = new byte[AES_KEY_BYTES];
        secureRandom.nextBytes(raw);
        SecretKey key = new SecretKeySpec(raw, "AES");
        Arrays.fill(raw, (byte) 0);
        return key;
    }

    public AesGcmResult aesGcmEncrypt(SecretKey key, byte[] plaintext, byte[] aad) {
        byte[] iv = new byte[GCM_IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = cipher(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad);
            return new AesGcmResult(iv, cipher.doFinal(plaintext));
        } catch (GeneralSecurityException e) {
            throw new CryptoException("ENCRYPTION_FAILED", "Unable to encrypt the payload", e);
        }
    }

    public byte[] aesGcmDecrypt(SecretKey key, byte[] iv, byte[] ciphertextWithTag, byte[] aad) {
        requireIvLength(iv);
        if (ciphertextWithTag.length < GCM_TAG_BYTES) {
            throw new CryptoException("MALFORMED_ENVELOPE", "Ciphertext is shorter than the GCM tag");
        }
        try {
            Cipher cipher = cipher(AES_GCM_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aad);
            return cipher.doFinal(ciphertextWithTag);
        } catch (GeneralSecurityException e) { // includes AEADBadTagException
            throw new CryptoException("DECRYPTION_FAILED", GENERIC_DECRYPT_MESSAGE, e);
        }
    }

    // ------------------------------------------------------------------ RSA-OAEP key wrapping

    public byte[] wrapSessionKey(SecretKey sessionKey, PublicKey recipientPublicKey) {
        if (!(recipientPublicKey instanceof RSAKey rsa) || rsa.getModulus().bitLength() < MIN_RSA_BITS) {
            throw new CryptoException("INVALID_PUBLIC_KEY", "Recipient key must be RSA with at least 2048 bits");
        }
        byte[] raw = sessionKey.getEncoded();
        try {
            Cipher cipher = cipher(RSA_OAEP_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, recipientPublicKey, oaepSpec(), secureRandom);
            return cipher.doFinal(raw);
        } catch (GeneralSecurityException e) {
            throw new CryptoException("KEY_WRAP_FAILED", "Unable to wrap the session key", e);
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    public SecretKey unwrapSessionKey(byte[] wrappedKey, PrivateKey privateKey) {
        if (!(privateKey instanceof RSAKey rsa)) {
            throw new CryptoException("INVALID_PRIVATE_KEY", "Unwrap key must be an RSA private key");
        }
        int modulusBytes = (rsa.getModulus().bitLength() + 7) / 8;
        if (wrappedKey.length != modulusBytes) {
            throw new CryptoException("DECRYPTION_FAILED", GENERIC_DECRYPT_MESSAGE);
        }
        byte[] raw = null;
        try {
            Cipher cipher = cipher(RSA_OAEP_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, privateKey, oaepSpec());
            raw = cipher.doFinal(wrappedKey);
            if (raw.length != AES_KEY_BYTES) {
                throw new CryptoException("DECRYPTION_FAILED", GENERIC_DECRYPT_MESSAGE);
            }
            return new SecretKeySpec(raw, "AES");
        } catch (GeneralSecurityException e) {
            throw new CryptoException("DECRYPTION_FAILED", GENERIC_DECRYPT_MESSAGE, e);
        } finally {
            if (raw != null) {
                Arrays.fill(raw, (byte) 0);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The transformation string alone leaves MGF1 on SHA-1 in SunJCE, which breaks interoperability
     * with WebCrypto/BouncyCastle clients; MGF1-SHA-256 is therefore pinned explicitly.
     */
    private static OAEPParameterSpec oaepSpec() {
        return new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
    }

    private static void requireIvLength(byte[] iv) {
        if (iv.length != GCM_IV_BYTES) {
            throw new CryptoException("INVALID_IV_LENGTH",
                    "IV must be exactly " + GCM_IV_BYTES + " bytes");
        }
    }

    private static Cipher cipher(String transformation) {
        try {
            return Cipher.getInstance(transformation);
        } catch (NoSuchAlgorithmException | NoSuchPaddingException e) {
            throw new IllegalStateException(transformation + " is unavailable in this JVM", e);
        }
    }

    /** Convenience for callers that need the payload as text. */
    public static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
