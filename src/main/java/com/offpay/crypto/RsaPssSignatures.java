package com.offpay.crypto;

import com.offpay.exception.CryptoException;
import java.security.InvalidAlgorithmParameterException;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;

/**
 * RSASSA-PSS with SHA-256, MGF1(SHA-256), 32-byte salt, trailer 1. This is what "SHA256withRSA/PSS"
 * denotes in other providers; the JDK exposes it as {@code RSASSA-PSS} plus explicit parameters.
 */
public final class RsaPssSignatures {

    private static final String ALGORITHM = "RSASSA-PSS";

    private RsaPssSignatures() {
    }

    public static PSSParameterSpec parameterSpec() {
        return new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1);
    }

    public static byte[] sign(PrivateKey key, byte[] data) {
        try {
            Signature signature = newSignature();
            signature.initSign(key);
            signature.update(data);
            return signature.sign();
        } catch (InvalidKeyException | SignatureException e) {
            throw new CryptoException("SIGNING_FAILED", "Unable to sign data", e);
        }
    }

    /** @return true only if the signature is valid; malformed signatures are simply invalid. */
    public static boolean verify(PublicKey key, byte[] data, byte[] signatureBytes) {
        try {
            Signature signature = newSignature();
            signature.initVerify(key);
            signature.update(data);
            return signature.verify(signatureBytes);
        } catch (SignatureException e) {
            return false;
        } catch (InvalidKeyException e) {
            throw new CryptoException("INVALID_PUBLIC_KEY", "Public key cannot be used for verification", e);
        }
    }

    private static Signature newSignature() {
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.setParameter(parameterSpec());
            return signature;
        } catch (NoSuchAlgorithmException | InvalidAlgorithmParameterException e) {
            throw new IllegalStateException("RSASSA-PSS is unavailable in this JVM", e);
        }
    }
}
