package com.offpay.relay;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.integration.SettlementGateway;
import com.offpay.quarantine.QuarantineReason;
import com.offpay.quarantine.QuarantineService;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class RelayService {

    private final SettlementGateway settlement;
    private final QuarantineService quarantine;

    public RelayService(SettlementGateway settlement, QuarantineService quarantine) {
        this.settlement = settlement;
        this.quarantine = quarantine;
    }

    public RelayReceiptResponse receive(RelayPacketRequest request) {
        if (request.relayPeerId() == null || request.relayPeerId().isBlank()) {
            throw new IllegalArgumentException("relayPeerId is required");
        }
        EncryptedPaymentEnvelope envelope = request.envelope();
        Optional<QuarantineReason> invalid = EnvelopeValidator.check(envelope);
        if (invalid.isPresent()) {
            return quarantined(request, invalid.get(), "Rejected at relay intake");
        }
        SettlementGateway.Outcome outcome = settlement.settle(envelope, "PEER_RELAY");
        if (outcome.status() == SettlementGateway.Status.REJECTED) {
            return quarantined(request, QuarantineReason.valueOf(outcome.rejection().name()),
                    outcome.detail());
        }
        return new RelayReceiptResponse(outcome.status().name(),
                String.valueOf(envelope.idempotencyKey()), outcome.transactionId(), null);
    }

    private RelayReceiptResponse quarantined(RelayPacketRequest request, QuarantineReason reason,
                                             String detail) {
        EncryptedPaymentEnvelope envelope = request.envelope();
        var item = quarantine.quarantine(envelope, reason, detail,
                Map.of("relayPeerId", request.relayPeerId()));
        String key = envelope == null || envelope.idempotencyKey() == null
                ? null : envelope.idempotencyKey().toString();
        // No idempotency record here: a relay could otherwise block the genuine packet.
        return new RelayReceiptResponse("QUARANTINED", key, null, item.id());
    }
}
