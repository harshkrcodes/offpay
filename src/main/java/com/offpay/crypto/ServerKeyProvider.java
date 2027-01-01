package com.offpay.crypto;

import com.offpay.exception.CryptoException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Holds the server's RSA-2048 keypair used to unwrap AES session keys. */
@Slf4j
@Component
public class ServerKeyProvider {

    public static final int REQUIRED_KEY_BITS = 2048;

    private final RSAPublicKey publicKey;
    private final RSAPrivateKey privateKey;
    private final String publicKeyPem;
    private final String fingerprintSha256;
    private final boolean ephemeral;

    public ServerKeyProvider(ServerCryptoProperties properties) {
        boolean hasPrivate = StringUtils.hasText(properties.privateKeyPem());
        boolean hasPublic = StringUtils.hasText(properties.publicKeyPem());
        if (hasPrivate != hasPublic) {
            throw new IllegalStateException("offpay.crypto.server.private-key-pem and public-key-pem must be "
                    + "configured together (or both left empty)");
        }

        if (hasPrivate) {
            try {
                this.publicKey = PemUtils.parseRsaPublicKey(properties.publicKeyPem());
                this.privateKey = PemUtils.parseRsaPrivateKey(properties.privateKeyPem());
            } catch (CryptoException e) {
                throw new IllegalStateException("Invalid server RSA key configuration: " + e.getMessage(), e);
            }
            this.ephemeral = false;
        } else {
            if (!properties.allowEphemeral()) {
                throw new IllegalStateException("No server RSA keypair configured and "
                        + "offpay.crypto.server.allow-ephemeral=false; refusing to start");
            }
            KeyPair generated = generateKeyPair();
            this.publicKey = (RSAPublicKey) generated.getPublic();
            this.privateKey = (RSAPrivateKey) generated.getPrivate();
            this.ephemeral = true;
        }

        requireKeySize(publicKey.getModulus().bitLength(), "public");
        requireKeySize(privateKey.getModulus().bitLength(), "private");
        if (!publicKey.getModulus().equals(privateKey.getModulus())) {
            throw new IllegalStateException("Configured server public and private keys do not form a pair");
        }

        this.publicKeyPem = PemUtils.toPem(publicKey);
        this.fingerprintSha256 = PemUtils.fingerprintSha256Hex(publicKey);

        if (ephemeral) {
            log.warn("*** EPHEMERAL SERVER RSA KEY IN USE *** No keypair configured; generated RSA-{} key "
                            + "(fingerprint {}). It changes on every restart and invalidates in-flight envelopes. "
                            + "Use ONLY for local dev/tests; configure offpay.crypto.server.* for any real environment.",
                    REQUIRED_KEY_BITS, fingerprintSha256);
        } else {
            log.info("Loaded server RSA-{} keypair (fingerprint {})", REQUIRED_KEY_BITS, fingerprintSha256);
        }
    }

    public RSAPublicKey getPublicKey() {
        return publicKey;
    }

    public RSAPrivateKey getPrivateKey() {
        return privateKey;
    }

    public String getPublicKeyPem() {
        return publicKeyPem;
    }

    /** Lowercase hex SHA-256 of the DER SubjectPublicKeyInfo. */
    public String getFingerprintSha256() {
        return fingerprintSha256;
    }

    public boolean isEphemeral() {
        return ephemeral;
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(REQUIRED_KEY_BITS, new SecureRandom());
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA is unavailable in this JVM", e);
        }
    }

    private static void requireKeySize(int bits, String which) {
        if (bits != REQUIRED_KEY_BITS) {
            throw new IllegalStateException("Server " + which + " key must be RSA-" + REQUIRED_KEY_BITS
                    + " but is " + bits + " bits");
        }
    }
}
