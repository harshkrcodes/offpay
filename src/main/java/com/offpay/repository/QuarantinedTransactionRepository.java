package com.offpay.repository;

import com.offpay.domain.entity.QuarantinedTransaction;
import com.offpay.domain.enums.ResolutionStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuarantinedTransactionRepository extends JpaRepository<QuarantinedTransaction, UUID> {

    Page<QuarantinedTransaction> findByResolutionStatus(ResolutionStatus status, Pageable pageable);

    List<QuarantinedTransaction> findByIdempotencyKey(UUID idempotencyKey);

    long countByResolutionStatus(ResolutionStatus status);
}
