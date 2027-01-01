package com.offpay.integration;

import com.offpay.domain.QuarantinedTransaction;
import com.offpay.quarantine.QuarantineCase;
import com.offpay.quarantine.QuarantineReason;
import com.offpay.quarantine.QuarantineTriageService.Classification;
import com.offpay.quarantine.QuarantineTriageService.Triage;
import com.offpay.repository.QuarantinedTransactionRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** ADAPTER: maps QuarantineCase to your QuarantinedTransaction entity (UUID id assumed). */
@Component
public class JpaQuarantineStore implements QuarantineStore {

    private final QuarantinedTransactionRepository repository;

    public JpaQuarantineStore(QuarantinedTransactionRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public void save(QuarantineCase c) {
        QuarantinedTransaction e = repository.findById(c.id()).orElseGet(QuarantinedTransaction::new);
        e.setId(c.id());
        e.setSenderDeviceId(c.senderDeviceId());
        e.setIdempotencyKey(c.idempotencyKey());
        e.setReason(c.reason().name());
        e.setDetail(c.detail());
        e.setRawPayload(c.rawJson());
        e.setS3ArchiveKey(c.s3ArchiveKey());
        e.setRiskScore(c.triage().riskScore());
        e.setAiClassification(c.triage().aiClassification().name());
        e.setAiRecommendedAction(c.triage().aiRecommendedAction());
        e.setAiRationale(c.triage().aiRationale());
        e.setStatus(c.status().name());
        e.setResolutionNote(c.resolutionNote());
        e.setCreatedAt(c.createdAt());
        repository.save(e);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<QuarantineCase> findById(UUID id) {
        return repository.findById(id).map(this::toCase);
    }

    @Override
    @Transactional(readOnly = true)
    public List<QuarantineCase> findAll() {
        return repository.findAll().stream().map(this::toCase).toList();
    }

    // Needs @Version on the entity so two concurrent resolutions cannot both win.
    @Override
    @Transactional
    public boolean resolve(UUID id, QuarantineCase.Status resolution, String note) {
        QuarantinedTransaction e = repository.findById(id).orElse(null);
        if (e == null || !QuarantineCase.Status.PENDING.name().equals(e.getStatus())) {
            return false;
        }
        e.setStatus(resolution.name());
        e.setResolutionNote(note);
        return true;
    }

    private QuarantineCase toCase(QuarantinedTransaction e) {
        return new QuarantineCase(e.getId(), e.getSenderDeviceId(), e.getIdempotencyKey(),
                QuarantineReason.valueOf(e.getReason()), e.getDetail(), e.getRawPayload(),
                e.getS3ArchiveKey(),
                new Triage(e.getRiskScore(), Classification.valueOf(e.getAiClassification()),
                        e.getAiRecommendedAction(), e.getAiRationale()),
                QuarantineCase.Status.valueOf(e.getStatus()), e.getResolutionNote(), e.getCreatedAt());
    }
}
