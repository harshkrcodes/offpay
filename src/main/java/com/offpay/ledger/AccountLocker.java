package com.offpay.ledger;

import com.offpay.domain.entity.Account;
import com.offpay.exception.ResourceNotFoundException;
import com.offpay.repository.AccountRepository;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Locks several accounts in ONE statement ({@code ... ORDER BY id FOR UPDATE}), so every transaction in the
 * system acquires account row locks in the same database-defined order. Duplicate ids are collapsed.
 *
 * <p>Global lock order used by the settlement and allowance flows (never violate it):
 * device row, then offline allowance rows, then account rows.
 */
@Component
@RequiredArgsConstructor
public class AccountLocker {

    private final AccountRepository accountRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Account> lockAll(Collection<UUID> accountIds) {
        TreeSet<UUID> distinct = new TreeSet<>(accountIds);
        List<Account> locked = accountRepository.findAllByIdForUpdate(distinct);
        Map<UUID, Account> byId = new LinkedHashMap<>();
        for (Account account : locked) {
            byId.put(account.getId(), account);
        }
        for (UUID id : distinct) {
            if (!byId.containsKey(id)) {
                throw new ResourceNotFoundException("Account", id);
            }
        }
        return byId;
    }
}
