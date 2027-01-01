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
    @Query("delete from IdempotencyRecord r where r.expiresAt < :now and r.status <> :processing")
    int deleteExpired(@Param("now") Instant now, @Param("processing") IdempotencyStatus processing);

    /**
     * Atomically claims an idempotency key (status PROCESSING). {@code ON CONFLICT DO NOTHING} makes a
     * concurrent claimer wait for the in-flight transaction to finish, then report 0 rows if it committed
     * (or insert normally if it rolled back). Returns 0 on a duplicate key OR duplicate (device, nonce).
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO idempotency_records
                (idempotency_key, sender_device_id, tx_nonce, payload_sha256, status, expires_at, created_at, updated_at)
            VALUES (:key, :deviceId, :nonce, :payloadSha256, 'PROCESSING', :expiresAt, now(), now())
            ON CONFLICT DO NOTHING
            """)
    int claim(@Param("key") UUID key,
              @Param("deviceId") UUID deviceId,
              @Param("nonce") long nonce,
              @Param("payloadSha256") String payloadSha256,
              @Param("expiresAt") Instant expiresAt);
}
