package com.offpay.integration;

import com.offpay.domain.entity.QuarantinedTransaction;
import com.offpay.domain.enums.QuarantineReasonCode;
import com.offpay.domain.enums.ResolutionStatus;
import com.offpay.quarantine.QuarantineCase;
import com.offpay.quarantine.QuarantineReason;
import com.offpay.quarantine.QuarantineTriageService.Classification;
import com.offpay.quarantine.QuarantineTriageService.Triage;
import com.offpay.repository.QuarantinedTransactionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** ADAPTER: maps QuarantineCase to QuarantinedTransaction entity. */
@Component
public class JpaQuarantineStore implements QuarantineStore {

    private final QuarantinedTransactionRepository repository;

    public JpaQuarantineStore(QuarantinedTransactionRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public void save(QuarantineCase c) {
        QuarantinedTransaction existing = c.id() != null ? repository.findById(c.id()).orElse(null) : null;
        if (existing != null) {
            existing.setS3ArchiveKey(c.s3ArchiveKey());
            if (c.triage() != null) {
                existing.setAiRiskScore(c.triage().riskScore());
                existing.setAiClassification(c.triage().aiClassification().name());
                existing.setAiRecommendedAction(c.triage().aiRecommendedAction());
                existing.setAiRationale(c.triage().aiRationale());
            }
            repository.save(existing);
            return;
        }

        QuarantinedTransaction entity = QuarantinedTransaction.builder()
                .idempotencyKey(toUuid(c.idempotencyKey()))
                .senderDeviceId(toUuid(c.senderDeviceId()))
                .reasonCode(QuarantineReasonCode.valueOf(c.reason().name()))
                .reasonDetail(c.detail())
                .rawEnvelopeJson(c.rawJson())
                .s3ArchiveKey(c.s3ArchiveKey())
                .aiRiskScore(c.triage() != null ? c.triage().riskScore() : null)
                .aiClassification(c.triage() != null ? c.triage().aiClassification().name() : null)
                .aiRecommendedAction(c.triage() != null ? c.triage().aiRecommendedAction() : null)
                .aiRationale(c.triage() != null ? c.triage().aiRationale() : null)
                .resolutionStatus(toResolutionStatus(c.status()))
                .build();
        repository.save(entity);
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

    @Override
    @Transactional
    public boolean resolve(UUID id, QuarantineCase.Status resolution, String note) {
        QuarantinedTransaction e = repository.findById(id).orElse(null);
        if (e == null || e.getResolutionStatus() != ResolutionStatus.PENDING_REVIEW) {
            return false;
        }
        e.resolve(toResolutionStatus(resolution), Instant.now());
        if (note != null && !note.isBlank()) {
            e.setAiRationale(note);
        }
        repository.save(e);
        return true;
    }

    private QuarantineCase toCase(QuarantinedTransaction e) {
        Triage triage = new Triage(
                e.getAiRiskScore() != null ? e.getAiRiskScore() : 0,
                e.getAiClassification() != null ? Classification.valueOf(e.getAiClassification()) : Classification.values()[0],
                e.getAiRecommendedAction(),
                e.getAiRationale()
        );
        return new QuarantineCase(
                e.getQuarantineId(),
                e.getSenderDeviceId() != null ? e.getSenderDeviceId().toString() : null,
                e.getIdempotencyKey() != null ? e.getIdempotencyKey().toString() : null,
                QuarantineReason.valueOf(e.getReasonCode().name()),
                e.getReasonDetail(),
                e.getRawEnvelopeJson(),
                e.getS3ArchiveKey(),
                triage,
                toCaseStatus(e.getResolutionStatus()),
                e.getAiRationale(),
                e.getCreatedAt()
        );
    }

    private UUID toUuid(Object value) {
        if (value == null) return null;
        if (value instanceof UUID u) return u;
        return UUID.fromString(String.valueOf(value));
    }

    private ResolutionStatus toResolutionStatus(QuarantineCase.Status status) {
        if (status == null || status == QuarantineCase.Status.PENDING) {
            return ResolutionStatus.PENDING_REVIEW;
        }
        return ResolutionStatus.valueOf(status.name());
    }

    private QuarantineCase.Status toCaseStatus(ResolutionStatus status) {
        if (status == null || status == ResolutionStatus.PENDING_REVIEW) {
            return QuarantineCase.Status.PENDING;
        }
        return QuarantineCase.Status.valueOf(status.name());
    }
}