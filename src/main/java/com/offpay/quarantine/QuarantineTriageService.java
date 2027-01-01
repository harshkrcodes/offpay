package com.offpay.quarantine;

import com.offpay.crypto.EncryptedPaymentEnvelope;

/** Advisory only. Implementations receive no repositories and cannot touch balances. */
public interface QuarantineTriageService {

    enum Classification {
        BENIGN_NETWORK_DELAY, STALE_PACKET, SUSPECTED_REPLAY_ATTACK, LOCAL_LEDGER_TAMPERING,
        SUSPECTED_FORGERY, MISSING_PACKETS, MALFORMED_PAYLOAD
    }

    record Triage(int riskScore, Classification aiClassification,
                  String aiRecommendedAction, String aiRationale) { }

    Triage triage(EncryptedPaymentEnvelope envelope, QuarantineReason reason);
}
