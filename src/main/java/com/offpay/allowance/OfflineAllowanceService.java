package com.offpay.allowance;

import com.offpay.domain.Money;
import com.offpay.domain.entity.Account;
import com.offpay.domain.entity.JournalEntry;
import com.offpay.domain.entity.LedgerPosting;
import com.offpay.domain.entity.OfflineAllowance;
import com.offpay.domain.entity.RegisteredDevice;
import com.offpay.domain.enums.AllowanceStatus;
import com.offpay.domain.enums.TxType;
import com.offpay.exception.DeviceRegistrationException;
import com.offpay.exception.ResourceNotFoundException;
import com.offpay.ledger.AccountLocker;
import com.offpay.ledger.SystemAccountService;
import com.offpay.repository.AccountRepository;
import com.offpay.repository.JournalEntryRepository;
import com.offpay.repository.LedgerPostingRepository;
import com.offpay.repository.OfflineAllowanceRepository;
import com.offpay.repository.RegisteredDeviceRepository;
import com.offpay.settlement.SettlementProperties;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class OfflineAllowanceService {

    private final RegisteredDeviceRepository deviceRepository;
    private final OfflineAllowanceRepository allowanceRepository;
    private final JournalEntryRepository journalRepository;
    private final LedgerPostingRepository postingRepository;
    private final AccountRepository accountRepository;
    private final SystemAccountService systemAccounts;
    private final AccountLocker accountLocker;
    private final Clock clock;
    private final SettlementProperties properties;

    /**
     * Reserves funds for offline spending. Lock order: device row, then accounts (sorted by the database).
     * Journal OFFLINE_LOCK: DEBIT the user's available balance, CREDIT the currency's escrow account.
     */
    @Transactional
    public OfflineAllowanceResponse lockAllowance(LockOfflineAllowanceRequest request) {
        Money.requirePositive(request.amount());
        int ttlMinutes = request.ttlMinutes();
        if (ttlMinutes < 1 || ttlMinutes > properties.maxAllowanceTtlMinutes()) {
            throw new IllegalArgumentException(
                    "ttlMinutes must be between 1 and " + properties.maxAllowanceTtlMinutes());
        }
        BigDecimal amount = Money.normalize(request.amount());
        Instant now = clock.instant();

        RegisteredDevice device = deviceRepository.findByIdForUpdate(request.deviceId())
                .orElseThrow(() -> new ResourceNotFoundException("Device", request.deviceId()));
        if (!device.isActive() || !device.getAccount().getId().equals(request.accountId())) {
            throw new DeviceRegistrationException("Device is not an active device of the given account");
        }

        String currency = accountRepository.findCurrencyById(request.accountId())
                .orElseThrow(() -> new ResourceNotFoundException("Account", request.accountId()));
        UUID escrowId = systemAccounts.ensureEscrowAccountId(currency);
        Map<UUID, Account> locked = accountLocker.lockAll(List.of(request.accountId(), escrowId));
        Account account = locked.get(request.accountId());
        Account escrow = locked.get(escrowId);

        account.reserveForOffline(amount); // ACTIVE check, sufficient availableBalance, cap += amount
        escrow.credit(amount);

        OfflineAllowance allowance = allowanceRepository.save(OfflineAllowance.builder()
                .account(account)
                .device(device)
                .allocatedAmount(amount)
                .remainingAmount(amount)
                .expiresAt(now.plus(Duration.ofMinutes(ttlMinutes)))
                .status(AllowanceStatus.ACTIVE)
                .build());

        JournalEntry journal = journalRepository.save(JournalEntry.builder()
                .idempotencyKey(UUID.randomUUID())
                .txType(TxType.OFFLINE_LOCK)
                .sender(account)
                .receiver(escrow)
                .currency(currency)
                .build());
        postingRepository.save(LedgerPosting.debit(journal, account, amount, account.getAvailableBalance()));
        postingRepository.save(LedgerPosting.credit(journal, escrow, amount, escrow.getAvailableBalance()));

        log.info("Locked offline allowance {} of {} {} for device {} (journal {})", allowance.getLockId(),
                amount, currency, device.getDeviceId(), journal.getJournalId());
        return new OfflineAllowanceResponse(allowance.getLockId(), account.getId(), device.getDeviceId(),
                allowance.getAllocatedAmount(), allowance.getRemainingAmount(), currency,
                allowance.getExpiresAt(), allowance.getStatus(), journal.getJournalId(),
                account.getAvailableBalance(), account.getOfflineLockedCap());
    }
}
