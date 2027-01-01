package com.offpay.crypto;

import com.offpay.domain.Money;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Canonical payment fields and the SHA-256 helper whose output is stored in
 * {@code idempotency_records.payload_sha256} (64 lowercase hex chars).
 */
public final class PayloadHasher {

    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    private PayloadHasher() {
    }

    /** The business fields of a payment that define its identity for replay/idempotency checks. */
    public record PaymentFields(UUID senderAccountId, UUID receiverAccountId, BigDecimal amount, String currency) {
    }

    /** UTF-8 of {@code v1|sender|receiver|amount(4dp plain)|CUR}. */
    public static byte[] canonicalBytes(PaymentFields fields) {
        if (fields == null || fields.senderAccountId() == null || fields.receiverAccountId() == null
                || fields.currency() == null) {
            throw new IllegalArgumentException("Payment fields must all be present");
        }
        Money.requirePositive(fields.amount());
        if (!CURRENCY.matcher(fields.currency()).matches()) {
            throw new IllegalArgumentException("Currency must be an upper-case ISO-4217 code");
        }
        String canonical = "v1|" + fields.senderAccountId() + "|" + fields.receiverAccountId() + "|"
                + Money.normalize(fields.amount()).toPlainString() + "|" + fields.currency();
        return canonical.getBytes(StandardCharsets.UTF_8);
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public static String sha256Hex(PaymentFields fields) {
        return sha256Hex(canonicalBytes(fields));
    }
}
