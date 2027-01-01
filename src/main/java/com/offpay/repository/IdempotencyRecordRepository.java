package com.offpay.repository;

import com.offpay.domain.entity.IdempotencyRecord;
import com.offpay.domain.enums.IdempotencyStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from IdempotencyRecord r where r.idempotencyKey = :key")
    Optional<IdempotencyRecord> findByIdempotencyKeyForUpdate(@Param("key") UUID key);

    Optional<IdempotencyRecord> findBySenderDevice_DeviceIdAndTxNonce(UUID deviceId, long txNonce);

    /** Purges expired records that are not mid-flight. Returns the number of rows deleted. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from IdempotencyRecord r where r.expiresAt < :now and r.status <> :inProgress")
    int deleteExpired(@Param("now") Instant now, @Param("inProgress") IdempotencyStatus inProgress);
}
