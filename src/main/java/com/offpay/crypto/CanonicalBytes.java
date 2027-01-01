package com.offpay.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Wire-exact byte layouts shared by clients/simulators and the server. All integers are big-endian.
 *
 * <pre>
 * signingInput = "OFFPAY-PAY-SIG-v1"(ASCII) | int32 payloadLen | payload | idempotencyKey(16B: msb,lsb)
 *                | int64 nonce | int64 ttlExpiresAtEpochMs
 * gcmAad       = "OFFPAY-ENV-AAD-v1"(ASCII) | int32 envelopeVersion | senderDeviceId(16B) | idempotencyKey(16B)
 *                | int64 nonce | int64 ttlExpiresAtEpochMs
 * </pre>
 *
 * The payload is the exact canonical JSON byte sequence that was encrypted (sign-then-encrypt).
 * The length prefix makes the concatenation unambiguous.
 */
public final class CanonicalBytes {

    private static final byte[] SIGNATURE_TAG = "OFFPAY-PAY-SIG-v1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] AAD_TAG = "OFFPAY-ENV-AAD-v1".getBytes(StandardCharsets.US_ASCII);

    private CanonicalBytes() {
    }

    public static byte[] signingInput(byte[] canonicalPayload, UUID idempotencyKey, long nonce,
                                      long ttlExpiresAtEpochMs) {
        ByteBuffer buf = ByteBuffer.allocate(SIGNATURE_TAG.length + 4 + canonicalPayload.length + 16 + 8 + 8);
        buf.put(SIGNATURE_TAG);
        buf.putInt(canonicalPayload.length);
        buf.put(canonicalPayload);
        putUuid(buf, idempotencyKey);
        buf.putLong(nonce);
        buf.putLong(ttlExpiresAtEpochMs);
        return buf.array();
    }

    public static byte[] gcmAad(int envelopeVersion, UUID senderDeviceId, UUID idempotencyKey, long nonce,
                                long ttlExpiresAtEpochMs) {
        ByteBuffer buf = ByteBuffer.allocate(AAD_TAG.length + 4 + 16 + 16 + 8 + 8);
        buf.put(AAD_TAG);
        buf.putInt(envelopeVersion);
        putUuid(buf, senderDeviceId);
        putUuid(buf, idempotencyKey);
        buf.putLong(nonce);
        buf.putLong(ttlExpiresAtEpochMs);
        return buf.array();
    }

    private static void putUuid(ByteBuffer buf, UUID id) {
        buf.putLong(id.getMostSignificantBits());
        buf.putLong(id.getLeastSignificantBits());
    }
}
