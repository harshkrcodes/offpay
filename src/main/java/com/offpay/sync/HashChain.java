package com.offpay.sync;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Client and server must use this exact encoding: each field is written as length:value */
public final class HashChain {

    private HashChain() { }

    public static String compute(EncryptedPaymentEnvelope e, long localSeqNo, String prevTxHash) {
        StringBuilder canonical = new StringBuilder();
        Object[] fields = {prevTxHash, localSeqNo, e.envelopeVersion(), e.senderDeviceId(),
                e.idempotencyKey(), e.nonce(), e.ttlExpiresAtEpochMs(), e.wrappedAesKeyB64(),
                e.ivB64(), e.ciphertextB64(), e.signatureB64()};
        for (Object field : fields) {
            String value = String.valueOf(field);
            canonical.append(value.length()).append(':').append(value);
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
