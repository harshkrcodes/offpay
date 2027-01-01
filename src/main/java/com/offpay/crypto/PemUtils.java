package com.offpay.crypto;

import com.offpay.exception.CryptoException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * RSA key parsing/encoding. Public keys are X.509 SubjectPublicKeyInfo ("BEGIN PUBLIC KEY"),
 * private keys are PKCS#8 ("BEGIN PRIVATE KEY"). Input may be PEM-armored or bare Base64 DER, and
 * literal "\n" sequences (common when PEMs are passed through env vars) are tolerated.
 */
public final class PemUtils {

    private static final Pattern ARMOR = Pattern.compile("-----(BEGIN|END)[A-Z0-9 ]+-----");
    private static final Base64.Encoder PEM_ENCODER =
            Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII));

    private PemUtils() {
    }

    public static RSAPublicKey parseRsaPublicKey(String pemOrBase64) {
        byte[] der = decodeBody(pemOrBase64);
        try {
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            if (key instanceof RSAPublicKey rsa) {
                return rsa;
            }
            throw new CryptoException("INVALID_PUBLIC_KEY", "Public key is not an RSA key");
        } catch (GeneralSecurityException e) {
            throw new CryptoException("INVALID_PUBLIC_KEY",
                    "Public key must be an RSA X.509 SubjectPublicKeyInfo (BEGIN PUBLIC KEY)", e);
        }
    }

    public static RSAPrivateKey parseRsaPrivateKey(String pemOrBase64) {
        byte[] der = decodeBody(pemOrBase64);
        try {
            var key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            if (key instanceof RSAPrivateKey rsa) {
                return rsa;
            }
            throw new CryptoException("INVALID_PRIVATE_KEY", "Private key is not an RSA key");
        } catch (GeneralSecurityException e) {
            throw new CryptoException("INVALID_PRIVATE_KEY",
                    "Private key must be an unencrypted RSA PKCS#8 key (BEGIN PRIVATE KEY)", e);
        }
    }

    public static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n" + PEM_ENCODER.encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }

    /** Lowercase hex SHA-256 over the DER-encoded SubjectPublicKeyInfo. */
    public static String fingerprintSha256Hex(PublicKey key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getEncoded()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static byte[] decodeBody(String input) {
        if (input == null || input.isBlank()) {
            throw new CryptoException("INVALID_KEY_ENCODING", "Key material is empty");
        }
        String text = input.replace("\\r", "").replace("\\n", "\n");
        if (text.contains("BEGIN RSA ")) {
            throw new CryptoException("INVALID_KEY_ENCODING",
                    "PKCS#1 keys are not supported; use X.509 (public) or PKCS#8 (private)");
        }
        String body = ARMOR.matcher(text).replaceAll("").replaceAll("\\s+", "");
        try {
            return Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException e) {
            throw new CryptoException("INVALID_KEY_ENCODING", "Key material is not valid Base64/PEM", e);
        }
    }
}
