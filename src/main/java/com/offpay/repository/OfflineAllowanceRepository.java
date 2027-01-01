package com.offpay.repository;

import com.offpay.domain.entity.OfflineAllowance;
import com.offpay.domain.enums.AllowanceStatus;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OfflineAllowanceRepository extends JpaRepository<OfflineAllowance, UUID> {

    /** SELECT ... FOR UPDATE by lock_id. Must run inside a transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from OfflineAllowance o where o.lockId = :lockId")
    Optional<OfflineAllowance> findByIdForUpdate(@Param("lockId") UUID lockId);

    /** Unexpired allowances of a device with the given status, soonest-expiring first, row-locked. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select o from OfflineAllowance o
            where o.device.deviceId = :deviceId
              and o.status = :status
              and o.expiresAt > :now
            order by o.expiresAt asc
            """)
    List<OfflineAllowance> findUsableByDeviceForUpdate(@Param("deviceId") UUID deviceId,
                                                       @Param("status") AllowanceStatus status,
                                                       @Param("now") Instant now);

    List<OfflineAllowance> findByAccount_IdAndStatus(UUID accountId, AllowanceStatus status);

    List<OfflineAllowance> findByStatusAndExpiresAtBefore(AllowanceStatus status, Instant cutoff);

    @Query("""
            select coalesce(sum(o.remainingAmount), 0) from OfflineAllowance o
            where o.account.id = :accountId and o.status = :status
            """)
    BigDecimal sumRemainingByAccountAndStatus(@Param("accountId") UUID accountId,
                                              @Param("status") AllowanceStatus status);
}
