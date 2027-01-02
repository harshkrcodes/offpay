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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** ADAPTER: maps QuarantineCase to QuarantinedTransaction entity. */
@Component
public class JpaQuarantineStore implements QuarantineStore {

    private final QuarantinedTransactionRepository repository;
    private final Map<UUID, UUID> caseToEntityId = new ConcurrentHashMap<>();

    public JpaQuarantineStore(QuarantinedTransactionRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public void save(QuarantineCase c) {
        UUID entityId = c.id() != null ? caseToEntityId.getOrDefault(c.id(), c.id()) : null;
        QuarantinedTransaction existing = entityId != null ? repository.findById(entityId).orElse(null) : null;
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
                .reasonCode(toReasonCode(c.reason()))
                .reasonDetail(c.detail())
                .rawEnvelopeJson(c.rawJson())
                .s3ArchiveKey(c.s3ArchiveKey())
                .aiRiskScore(c.triage() != null ? c.triage().riskScore() : null)
                .aiClassification(c.triage() != null ? c.triage().aiClassification().name() : null)
                .aiRecommendedAction(c.triage() != null ? c.triage().aiRecommendedAction() : null)
                .aiRationale(c.triage() != null ? c.triage().aiRationale() : null)
                .resolutionStatus(toResolutionStatus(c.status()))
                .build();
        QuarantinedTransaction saved = repository.save(entity);
        if (c.id() != null) {
            caseToEntityId.put(c.id(), saved.getQuarantineId());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<QuarantineCase> findById(UUID id) {
        UUID entityId = caseToEntityId.getOrDefault(id, id);
        return repository.findById(entityId).map(this::toCase);
    }

    @Override
    @Transactional(readOnly = true)
    public List<QuarantineCase> findAll() {
        return repository.findAll().stream().map(this::toCase).toList();
    }

    @Override
    @Transactional
    public boolean resolve(UUID id, QuarantineCase.Status resolution, String note) {
        UUID entityId = caseToEntityId.getOrDefault(id, id);
        QuarantinedTransaction e = repository.findById(entityId).orElse(null);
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
                toReason(e.getReasonCode()),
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

    private QuarantineReasonCode toReasonCode(QuarantineReason reason) {
        return switch (reason) {
            case INVALID_SIGNATURE -> QuarantineReasonCode.INVALID_SIGNATURE;
            case REPLAY -> QuarantineReasonCode.NONCE_REPLAY;
            case SEQUENCE_GAP -> QuarantineReasonCode.NONCE_GAP;
            case HASH_MISMATCH, BROKEN_CHAIN -> QuarantineReasonCode.PAYLOAD_HASH_MISMATCH;
            case TTL_EXPIRED -> QuarantineReasonCode.ALLOWANCE_EXPIRED;
            case MALFORMED, DECRYPTION_FAILED -> QuarantineReasonCode.MALFORMED_ENVELOPE;
        };
    }

    private QuarantineReason toReason(QuarantineReasonCode code) {
        return switch (code) {
            case INVALID_SIGNATURE -> QuarantineReason.INVALID_SIGNATURE;
            case NONCE_REPLAY -> QuarantineReason.REPLAY;
            case NONCE_GAP -> QuarantineReason.SEQUENCE_GAP;
            case PAYLOAD_HASH_MISMATCH -> QuarantineReason.HASH_MISMATCH;
            case ALLOWANCE_EXPIRED -> QuarantineReason.TTL_EXPIRED;
            default -> QuarantineReason.MALFORMED;
        };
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