package com.offpay.quarantine;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import org.springframework.stereotype.Service;

@Service
public class HeuristicTriageService implements QuarantineTriageService {

    private static final long BENIGN_LATENESS_MS = 15 * 60 * 1000L;

    @Override
    public Triage triage(EncryptedPaymentEnvelope envelope, QuarantineReason reason) {
        return switch (reason) {
            case TTL_EXPIRED -> expired(envelope);
            case INVALID_SIGNATURE -> new Triage(95, Classification.SUSPECTED_FORGERY,
                    "BLOCK_AND_REVIEW_DEVICE", "Signature does not verify for the sender device.");
            case DECRYPTION_FAILED -> new Triage(75, Classification.SUSPECTED_FORGERY,
                    "MANUAL_REVIEW", "Payload could not be decrypted or authenticated.");
            case REPLAY -> new Triage(85, Classification.SUSPECTED_REPLAY_ATTACK,
                    "DISMISS_AND_MONITOR", "Nonce was not newer than the last accepted one.");
            case HASH_MISMATCH -> new Triage(90, Classification.LOCAL_LEDGER_TAMPERING,
                    "REVIEW_DEVICE_LEDGER", "Recomputed hash differs from the supplied txHash.");
            case BROKEN_CHAIN -> new Triage(80, Classification.LOCAL_LEDGER_TAMPERING,
                    "REVIEW_DEVICE_LEDGER", "prevTxHash does not match the preceding record.");
            case SEQUENCE_GAP -> new Triage(50, Classification.MISSING_PACKETS,
                    "REQUEST_RESYNC", "One or more earlier sequence numbers are missing.");
            case MALFORMED -> new Triage(40, Classification.MALFORMED_PAYLOAD,
                    "DISMISS", "Envelope is missing required fields or is badly encoded.");
        };
    }

    private Triage expired(EncryptedPaymentEnvelope envelope) {
        long lateMs = System.currentTimeMillis() - envelope.ttlExpiresAtEpochMs();
        if (lateMs <= BENIGN_LATENESS_MS) {
            return new Triage(20, Classification.BENIGN_NETWORK_DELAY, "ASK_SENDER_TO_REISSUE",
                    "Packet expired shortly before arrival.");
        }
        return new Triage(55, Classification.STALE_PACKET, "MANUAL_REVIEW",
                "Packet arrived long after expiry.");
    }
}
