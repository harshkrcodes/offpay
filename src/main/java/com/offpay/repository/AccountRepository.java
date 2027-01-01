package com.offpay.repository;

import com.offpay.domain.entity.Account;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByHandle(String handle);

    boolean existsByHandle(String handle);

    /** SELECT ... FOR UPDATE. Must run inside a transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") UUID id);

    /** Locks several accounts in ascending id order to keep lock acquisition deterministic (deadlock avoidance). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id")
    List<Account> findAllByIdForUpdate(@Param("ids") Collection<UUID> ids);

    /** Scalar projections: they never load (and thus never cache a stale copy of) the Account entity. */
    @Query("select a.currency from Account a where a.id = :id")
    Optional<String> findCurrencyById(@Param("id") UUID id);

    @Query("select a.id from Account a where a.handle = :handle")
    Optional<UUID> findIdByHandle(@Param("handle") String handle);

    /** Race-free get-or-create for system accounts (all other columns use their DB defaults). */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO accounts (id, handle, currency) VALUES (:id, :handle, :currency)
            ON CONFLICT (handle) DO NOTHING
            """)
    int insertSystemAccountIfAbsent(@Param("id") UUID id,
                                    @Param("handle") String handle,
                                    @Param("currency") String currency);
}
