package com.offpay.integration;

import com.offpay.quarantine.QuarantineCase;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QuarantineStore {
    void save(QuarantineCase quarantineCase);
    Optional<QuarantineCase> findById(UUID id);
    List<QuarantineCase> findAll();
    /** Atomically moves PENDING to the given resolution. False if it was not PENDING. */
    boolean resolve(UUID id, QuarantineCase.Status resolution, String note);
}
