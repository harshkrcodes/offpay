package com.offpay.ledger;

import com.offpay.repository.AccountRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-currency system accounts. The offline escrow account is the double-entry counterparty of every
 * offline lock: locking DEBITs the user and CREDITs escrow; settling DEBITs escrow and CREDITs the receiver.
 * Its balance therefore always equals the sum of all outstanding offline allowances in that currency.
 */
@Service
@RequiredArgsConstructor
public class SystemAccountService {

    public static final String ESCROW_HANDLE_PREFIX = "SYSTEM_OFFLINE_ESCROW_";

    private final AccountRepository accountRepository;

    public static String escrowHandle(String currency) {
        return ESCROW_HANDLE_PREFIX + currency;
    }

    /** Returns the escrow account id for the currency, creating the account race-free if needed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID ensureEscrowAccountId(String currency) {
        String handle = escrowHandle(currency);
        Optional<UUID> existing = accountRepository.findIdByHandle(handle);
        if (existing.isPresent()) {
            return existing.get();
        }
        accountRepository.insertSystemAccountIfAbsent(UUID.randomUUID(), handle, currency);
        return accountRepository.findIdByHandle(handle)
                .orElseThrow(() -> new IllegalStateException("Escrow account missing after insert: " + handle));
    }
}
