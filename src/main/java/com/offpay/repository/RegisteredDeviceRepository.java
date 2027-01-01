package com.offpay.repository;

import com.offpay.domain.entity.RegisteredDevice;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RegisteredDeviceRepository extends JpaRepository<RegisteredDevice, UUID> {

    Optional<RegisteredDevice> findByDeviceIdAndActiveTrue(UUID deviceId);

    List<RegisteredDevice> findByAccount_Id(UUID accountId);

    /** Locks the device row so nonce advancement is serialized per device. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from RegisteredDevice d where d.deviceId = :deviceId")
    Optional<RegisteredDevice> findByIdForUpdate(@Param("deviceId") UUID deviceId);

    /** Scalar projection so verifying a signature never loads the device entity before it is row-locked. */
    @Query("select d.publicKeyPem from RegisteredDevice d where d.deviceId = :deviceId and d.active = true")
    Optional<String> findActivePublicKeyPem(@Param("deviceId") UUID deviceId);
}
