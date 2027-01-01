package com.offpay.crypto;

import com.offpay.exception.CryptoException;
import java.util.Base64;

/** Strict standard (RFC 4648, padded) Base64 used for every envelope field. */
public final class B64 {

    private B64() {
    }

    public static String encode(byte[] raw) {
        return Base64.getEncoder().encodeToString(raw);
    }

    public static byte[] decode(String field, String value) {
        if (value == null || value.isEmpty()) {
            throw new CryptoException("MALFORMED_ENVELOPE", field + " is missing");
        }
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            throw new CryptoException("MALFORMED_ENVELOPE", field + " is not valid Base64", e);
        }
    }
}
