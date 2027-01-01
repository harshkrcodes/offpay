package com.offpay.quarantine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.offpay.audit.AuditArchiveService;
import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.integration.QuarantineStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class QuarantineService {

    private static final Logger log = LoggerFactory.getLogger(QuarantineService.class);

    private final QuarantineStore store;
    private final AuditArchiveService archive;
    private final QuarantineTriageService triageService;
    private final ObjectMapper mapper;

    public QuarantineService(QuarantineStore store, AuditArchiveService archive,
                             QuarantineTriageService triageService, ObjectMapper mapper) {
        this.store = store;
        this.archive = archive;
        this.triageService = triageService;
        this.mapper = mapper;
    }

    /** envelope may be null. context holds extra fields such as relay peer or hashes. */
    public QuarantineCase quarantine(EncryptedPaymentEnvelope envelope, QuarantineReason reason,
                                     String detail, Map<String, String> context) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("quarantineId", id.toString());
        document.put("reason", reason.name());
        document.put("detail", detail);
        document.put("receivedAt", now.toString());
        document.put("context", context);
        document.put("envelope", envelope);
        String json = toJson(document);

        QuarantineCase created = new QuarantineCase(id,
                envelope == null ? null : text(envelope.senderDeviceId()),
                envelope == null ? null : text(envelope.idempotencyKey()),
                reason, detail, json, null, triageService.triage(envelope, reason),
                QuarantineCase.Status.PENDING, null, now);
        store.save(created); // evidence survives even if archival fails

        try {
            QuarantineCase archived =
                    created.withArchiveKey(archive.archiveQuarantinedPacket(id, json));
            store.save(archived);
            return archived;
        } catch (RuntimeException e) {
            log.error("Archival failed for quarantine {}", id, e);
            return created;
        }
    }

    public List<QuarantineCase> list() {
        return store.findAll();
    }

    /** Audit update only. REPROCESSED records an operator action and moves no money. */
    public QuarantineCase resolve(UUID id, QuarantineCase.Status resolution, String note) {
        if (resolution == null || resolution == QuarantineCase.Status.PENDING) {
            throw new IllegalArgumentException("resolution must be DISMISSED or REPROCESSED");
        }
        store.findById(id).orElseThrow(() -> new NoSuchElementException("Unknown quarantine " + id));
        if (!store.resolve(id, resolution, note)) {
            throw new IllegalStateException("Quarantine already resolved: " + id);
        }
        return store.findById(id).orElseThrow();
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private String toJson(Map<String, Object> document) {
        try {
            return mapper.writeValueAsString(document);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize quarantine document", e);
        }
    }
}
