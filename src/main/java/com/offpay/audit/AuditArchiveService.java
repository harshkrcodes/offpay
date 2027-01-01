package com.offpay.audit;

import java.util.UUID;

/** Durable archive for raw quarantined packets (forensics and dispute handling). */
public interface AuditArchiveService {

    /**
     * Archives the raw packet JSON.
     *
     * @return the storage key under which the packet was archived (persist it in
     *         {@code quarantined_transactions.s3_archive_key})
     */
    String archiveQuarantinedPacket(UUID quarantineId, String jsonPayload);
}
