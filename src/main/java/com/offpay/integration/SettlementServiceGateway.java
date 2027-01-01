package com.offpay.integration;

import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.domain.IdempotencyRecord;
import com.offpay.exception.CryptoException;
import com.offpay.exception.InvalidSignatureException;
import com.offpay.repository.IdempotencyRecordRepository;
import com.offpay.settlement.SettlementService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** ADAPTER: check every call into Phase 1-3 code against your real signatures. */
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
            var result = settlementService.settle(envelope, deliveryMode);
            Status status = result.duplicate() ? Status.DUPLICATE : Status.SETTLED;
            return new Outcome(status, String.valueOf(result.transactionId()), Rejection.NONE, null);
        } catch (InvalidSignatureException e) { // before CryptoException in case it is a subclass
            return rejected(Rejection.INVALID_SIGNATURE, e);
        } catch (CryptoException e) {
            return rejected(Rejection.DECRYPTION_FAILED, e);
        } catch (com.offpay.exception.ReplayAttackException e) {
            return rejected(Rejection.REPLAY, e);
        } catch (com.offpay.exception.ExpiredPacketException e) {
            return rejected(Rejection.TTL_EXPIRED, e);
        }
    }

    private Outcome rejected(Rejection rejection, RuntimeException e) {
        return new Outcome(Status.REJECTED, null, rejection, e.getMessage());
    }

    @Override
    @Transactional
    public void markQuarantined(EncryptedPaymentEnvelope envelope) {
        String key = String.valueOf(envelope.idempotencyKey());
        if (idempotencyRecords.findByIdempotencyKey(key).isPresent()) {
            return;
        }
        IdempotencyRecord record = new IdempotencyRecord();
        record.setIdempotencyKey(key);
        record.setStatus(IdempotencyRecord.Status.QUARANTINED);
        idempotencyRecords.save(record);
    }
}
