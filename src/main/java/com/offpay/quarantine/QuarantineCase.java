package com.offpay.quarantine;

import java.time.Instant;
import java.util.UUID;

public record QuarantineCase(UUID id, String senderDeviceId, String idempotencyKey,
                             QuarantineReason reason, String detail, String rawJson,
                             String s3ArchiveKey, QuarantineTriageService.Triage triage,
                             Status status, String resolutionNote, Instant createdAt) {

    public enum Status { PENDING, DISMISSED, REPROCESSED }

    QuarantineCase withArchiveKey(String key) {
        return new QuarantineCase(id, senderDeviceId, idempotencyKey, reason, detail, rawJson,
                key, triage, status, resolutionNote, createdAt);
    }
}
