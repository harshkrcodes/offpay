package com.offpay.domain.entity;

import com.offpay.domain.enums.QuarantineReasonCode;
import com.offpay.domain.enums.ResolutionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Holds packets rejected during settlement. Identifiers are plain UUIDs (no FKs) on purpose. */
@Entity
@Table(name = "quarantined_transactions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder
public class QuarantinedTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "quarantine_id", nullable = false, updatable = false)
    private UUID quarantineId;

    @Column(name = "idempotency_key", updatable = false)
    private UUID idempotencyKey;

    @Column(name = "sender_device_id", updatable = false)
    private UUID senderDeviceId;

    @Column(name = "relay_peer_id", length = 128, updatable = false)
    private String relayPeerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", nullable = false, length = 48, updatable = false)
    private QuarantineReasonCode reasonCode;

    @Column(name = "reason_detail", columnDefinition = "text", updatable = false)
    private String reasonDetail;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_envelope_json", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String rawEnvelopeJson;

    @Setter
    @Column(name = "ai_risk_score")
    private Integer aiRiskScore;

    @Setter
    @Column(name = "ai_classification", length = 48)
    private String aiClassification;

    @Setter
    @Column(name = "ai_recommended_action", length = 48)
    private String aiRecommendedAction;

    @Setter
    @Column(name = "ai_rationale", columnDefinition = "text")
    private String aiRationale;

    @Setter
    @Column(name = "s3_archive_key", length = 512)
    private String s3ArchiveKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "resolution_status", nullable = false, length = 24)
    @Builder.Default
    private ResolutionStatus resolutionStatus = ResolutionStatus.PENDING_REVIEW;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    public void resolve(ResolutionStatus outcome, Instant now) {
        if (outcome == ResolutionStatus.PENDING_REVIEW) {
            throw new IllegalArgumentException("Resolution outcome cannot be PENDING_REVIEW");
        }
        this.resolutionStatus = outcome;
        this.resolvedAt = now;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }
}
