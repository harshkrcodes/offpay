package com.offpay.repository;

import com.offpay.domain.entity.LedgerPosting;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerPostingRepository extends JpaRepository<LedgerPosting, UUID> {

    List<LedgerPosting> findByJournal_JournalId(UUID journalId);

    Page<LedgerPosting> findByAccount_IdOrderByCreatedAtDesc(UUID accountId, Pageable pageable);

    /** Reconciliation helper: the sum of signed deltas of an account's postings. */
    @Query("select coalesce(sum(p.signedDelta), 0) from LedgerPosting p where p.account.id = :accountId")
    BigDecimal sumSignedDeltaByAccountId(@Param("accountId") UUID accountId);
}
