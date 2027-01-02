package com.offpay.integration;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.exception.CryptoException;
import com.offpay.exception.DuplicateNonceException;
import com.offpay.exception.EnvelopeExpiredException;
import com.offpay.exception.InvalidSignatureException;
import com.offpay.repository.IdempotencyRecordRepository;
import com.offpay.settlement.ExecuteSettlementRequest;
import com.offpay.settlement.SettlementResponse;
import com.offpay.settlement.SettlementService;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** ADAPTER: bridges SettlementGateway to SettlementService and IdempotencyRecordRepository. */
@Component
public class SettlementServiceGateway implements SettlementGateway {

    private final SettlementService settlementService;
    private final IdempotencyRecordRepository idempotencyRecords;

    public SettlementServiceGateway(SettlementService settlementService,
                                    IdempotencyRecordRepository idempotencyRecords) {
        this.settlementService = settlementService;
        this.idempotencyRecords = idempotencyRecords;
    }

    // Deliberately not @Transactional: a rejected settlement must roll back on its own.
    @Override
    public Outcome settle(EncryptedPaymentEnvelope envelope, String deliveryMode) {
        try {
            SettlementResponse result = settlementService.execute(
                    new ExecuteSettlementRequest(envelope, deliveryMode, null));
            Status status = result.replayed() ? Status.DUPLICATE : Status.SETTLED;
            return new Outcome(status, String.valueOf(result.journalId()), Rejection.NONE, null);
        } catch (InvalidSignatureException e) {
            return rejected(Rejection.INVALID_SIGNATURE, e);
        } catch (CryptoException e) {
            return rejected(Rejection.DECRYPTION_FAILED, e);
        } catch (DuplicateNonceException e) {
            return rejected(Rejection.REPLAY, e);
        } catch (EnvelopeExpiredException e) {
            return rejected(Rejection.TTL_EXPIRED, e);
        }
    }

    private Outcome rejected(Rejection rejection, RuntimeException e) {
        return new Outcome(Status.REJECTED, null, rejection, e.getMessage());
    }

    @Override
    @Transactional
    public void markQuarantined(EncryptedPaymentEnvelope envelope) {
        if (envelope.idempotencyKey() == null) {
            return;
        }
        UUID key = UUID.fromString(String.valueOf(envelope.idempotencyKey()));
        idempotencyRecords.findById(key).ifPresent(record -> {
            record.markFailed(422, "{\"status\":\"QUARANTINED\"}");
            idempotencyRecords.save(record);
        });
    }
}