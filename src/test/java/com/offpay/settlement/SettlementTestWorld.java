package com.offpay.settlement;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.offpay.allowance.LockOfflineAllowanceRequest;
import com.offpay.allowance.OfflineAllowanceResponse;
import com.offpay.allowance.OfflineAllowanceService;
import com.offpay.crypto.B64;
import com.offpay.crypto.CanonicalBytes;
import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.crypto.HybridCryptoService;
import com.offpay.crypto.PemUtils;
import com.offpay.crypto.RsaPssSignatures;
import com.offpay.crypto.ServerCryptoProperties;
import com.offpay.crypto.ServerKeyProvider;
import com.offpay.device.DeviceKeyService;
import com.offpay.domain.entity.Account;
import com.offpay.domain.entity.IdempotencyRecord;
import com.offpay.domain.entity.JournalEntry;
import com.offpay.domain.entity.LedgerPosting;
import com.offpay.domain.entity.OfflineAllowance;
import com.offpay.domain.entity.RegisteredDevice;
import com.offpay.domain.enums.KeyAlgorithm;
import com.offpay.ledger.AccountLocker;
import com.offpay.ledger.SystemAccountService;
import com.offpay.repository.AccountRepository;
import com.offpay.repository.IdempotencyRecordRepository;
import com.offpay.repository.JournalEntryRepository;
import com.offpay.repository.LedgerPostingRepository;
import com.offpay.repository.OfflineAllowanceRepository;
import com.offpay.repository.RegisteredDeviceRepository;
import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * In-memory stand-in for PostgreSQL behind mocked repositories. It models the semantics the settlement
 * engine depends on: row locks held until the "transaction" ends ({@link #endTransaction()}), and an
 * atomic idempotency claim whose conflicting inserter waits for the in-flight transaction.
 * Real, un-mocked crypto and domain services are used on top of it.
 */
final class SettlementTestWorld {

    static final String CURRENCY = "INR";
    private static final KeyPair DEVICE_KEYS = rsa();
    private static final ServerKeyProvider SERVER_KEYS =
            new ServerKeyProvider(new ServerCryptoProperties(null, null, true));

    final Clock clock = Clock.fixed(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC);
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    final HybridCryptoService crypto = new HybridCryptoService(SERVER_KEYS);

    final UUID deviceId = UUID.randomUUID();
    final Account sender;
    final Account receiver;
    final RegisteredDevice device;

    final AccountRepository accountRepository = mock(AccountRepository.class);
    final RegisteredDeviceRepository deviceRepository = mock(RegisteredDeviceRepository.class);
    final IdempotencyRecordRepository idempotencyRepository = mock(IdempotencyRecordRepository.class);
    final OfflineAllowanceRepository allowanceRepository = mock(OfflineAllowanceRepository.class);
    final JournalEntryRepository journalRepository = mock(JournalEntryRepository.class);
    final LedgerPostingRepository postingRepository = mock(LedgerPostingRepository.class);

    final Map<UUID, Account> accounts = new ConcurrentHashMap<>();
    final List<OfflineAllowance> allowances = new CopyOnWriteArrayList<>();
    final List<JournalEntry> journals = new CopyOnWriteArrayList<>();
    final List<LedgerPosting> postings = new CopyOnWriteArrayList<>();
    final Map<UUID, IdempotencyRecord> idempotency = new ConcurrentHashMap<>();
    final Set<String> usedNonces = ConcurrentHashMap.newKeySet();

    private final Map<UUID, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final ThreadLocal<Deque<ReentrantLock>> held = ThreadLocal.withInitial(ArrayDeque::new);

    final OfflineAllowanceService allowanceService;
    final SettlementService settlementService;

    SettlementTestWorld() {
        sender = Account.builder().id(UUID.randomUUID()).handle("alice").currency(CURRENCY)
                .availableBalance(new BigDecimal("1000.0000")).build();
        receiver = Account.builder().id(UUID.randomUUID()).handle("bob").currency(CURRENCY)
                .availableBalance(new BigDecimal("0.0000")).build();
        accounts.put(sender.getId(), sender);
        accounts.put(receiver.getId(), receiver);
        device = RegisteredDevice.builder().deviceId(deviceId).account(sender)
                .publicKeyPem(PemUtils.toPem(DEVICE_KEYS.getPublic())).keyAlgorithm(KeyAlgorithm.RSA_2048).build();

        wireRepositories();

        DeviceKeyService deviceKeyService = new DeviceKeyService(accountRepository, deviceRepository);
        SystemAccountService systemAccounts = new SystemAccountService(accountRepository);
        AccountLocker accountLocker = new AccountLocker(accountRepository);
        SettlementProperties properties = new SettlementProperties(Duration.ofDays(7), 10_080L);
        allowanceService = new OfflineAllowanceService(deviceRepository, allowanceRepository, journalRepository,
                postingRepository, accountRepository, systemAccounts, accountLocker, clock, properties);
        settlementService = new SettlementService(crypto, deviceKeyService, deviceRepository,
                idempotencyRepository, allowanceRepository, journalRepository, postingRepository, systemAccounts,
                accountLocker, mapper, clock, properties);
    }

    // ------------------------------------------------------------------ scenario helpers

    OfflineAllowanceResponse lockAllowance(String amount, int ttlMinutes) {
        try {
            return allowanceService.lockAllowance(
                    new LockOfflineAllowanceRequest(sender.getId(), deviceId, new BigDecimal(amount), ttlMinutes));
        } finally {
            endTransaction();
        }
    }

    SettlementResponse settle(EncryptedPaymentEnvelope envelope) {
        try {
            return settlementService.execute(new ExecuteSettlementRequest(envelope, "relay-peer-1",
                    DeliveryMode.RELAY));
        } finally {
            endTransaction();
        }
    }

    long futureTtl() {
        return clock.millis() + 10 * 60_000L;
    }

    EncryptedPaymentEnvelope envelope(UUID idempotencyKey, long nonce, String amount) {
        return envelope(idempotencyKey, nonce, futureTtl(), amount, DEVICE_KEYS);
    }

    EncryptedPaymentEnvelope envelope(UUID idempotencyKey, long nonce, long ttlMs, String amount, KeyPair signer) {
        return envelope(new SettlementPayload(sender.getId(), receiver.getId(), new BigDecimal(amount), CURRENCY),
                idempotencyKey, nonce, ttlMs, signer);
    }

    EncryptedPaymentEnvelope envelope(SettlementPayload payload, UUID idempotencyKey, long nonce, long ttlMs,
                                      KeyPair signer) {
        try {
            byte[] bytes = mapper.writeValueAsBytes(payload);
            byte[] signature = RsaPssSignatures.sign(signer.getPrivate(),
                    CanonicalBytes.signingInput(bytes, idempotencyKey, nonce, ttlMs));
            return crypto.seal(bytes, deviceId, idempotencyKey, nonce, ttlMs, B64.encode(signature),
                    SERVER_KEYS.getPublicKey());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static KeyPair deviceKeys() {
        return DEVICE_KEYS;
    }

    static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Account escrow() {
        return accounts.values().stream()
                .filter(a -> a.getHandle().equals("SYSTEM_OFFLINE_ESCROW_" + CURRENCY))
                .findFirst().orElseThrow();
    }

    OfflineAllowance allowance() {
        return allowances.get(0);
    }

    BigDecimal netSignedDelta() {
        return postings.stream().map(LedgerPosting::getSignedDelta).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    List<JournalEntry> journalsOfType(com.offpay.domain.enums.TxType type) {
        return journals.stream().filter(j -> j.getTxType() == type).toList();
    }

    /** Models commit/rollback: releases every row lock the current thread acquired. */
    void endTransaction() {
        Deque<ReentrantLock> stack = held.get();
        while (!stack.isEmpty()) {
            stack.pop().unlock();
        }
    }

    // ------------------------------------------------------------------ fake database

    private void lock(UUID id) {
        ReentrantLock lock = locks.computeIfAbsent(id, k -> new ReentrantLock());
        if (!lock.isHeldByCurrentThread()) {
            lock.lock();
            held.get().push(lock);
        }
    }

    private void wireRepositories() {
        when(accountRepository.findCurrencyById(any(UUID.class))).thenAnswer(inv ->
                Optional.ofNullable(accounts.get(inv.<UUID>getArgument(0))).map(Account::getCurrency));
        when(accountRepository.findIdByHandle(anyString())).thenAnswer(inv ->
                accounts.values().stream().filter(a -> a.getHandle().equals(inv.<String>getArgument(0)))
                        .map(Account::getId).findFirst());
        when(accountRepository.insertSystemAccountIfAbsent(any(UUID.class), anyString(), anyString()))
                .thenAnswer(inv -> {
                    synchronized (accounts) {
                        UUID id = inv.getArgument(0);
                        String handle = inv.getArgument(1);
                        String currency = inv.getArgument(2);
                        if (accounts.values().stream().anyMatch(a -> a.getHandle().equals(handle))) {
                            return 0;
                        }
                        accounts.put(id, Account.builder().id(id).handle(handle).currency(currency).build());
                        return 1;
                    }
                });
        when(accountRepository.findAllByIdForUpdate(anyCollection())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            List<Account> result = new java.util.ArrayList<>();
            for (UUID id : new TreeSet<>(ids)) {
                lock(id);
                Account account = accounts.get(id);
                if (account != null) {
                    result.add(account);
                }
            }
            return result;
        });

        when(deviceRepository.findByIdForUpdate(any(UUID.class))).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            if (!deviceId.equals(id)) {
                return Optional.empty();
            }
            lock(id);
            return Optional.of(device);
        });
        when(deviceRepository.findActivePublicKeyPem(any(UUID.class))).thenAnswer(inv ->
                deviceId.equals(inv.<UUID>getArgument(0)) && device.isActive()
                        ? Optional.of(device.getPublicKeyPem()) : Optional.empty());

        when(idempotencyRepository.claim(any(UUID.class), any(UUID.class), anyLong(), anyString(),
                any(Instant.class))).thenAnswer(inv -> {
                    UUID key = inv.getArgument(0);
                    UUID dev = inv.getArgument(1);
                    long nonce = inv.getArgument(2);
                    String hash = inv.getArgument(3);
                    Instant expiresAt = inv.getArgument(4);
                    lock(key); // a conflicting inserter waits for the in-flight transaction
                    synchronized (idempotency) {
                        if (idempotency.containsKey(key) || !usedNonces.add(dev + ":" + nonce)) {
                            return 0;
                        }
                        idempotency.put(key, IdempotencyRecord.builder().idempotencyKey(key)
                                .senderDevice(device).txNonce(nonce).payloadSha256(hash).expiresAt(expiresAt)
                                .build());
                        return 1;
                    }
                });
        when(idempotencyRepository.findById(any(UUID.class))).thenAnswer(inv ->
                Optional.ofNullable(idempotency.get(inv.<UUID>getArgument(0))));
        when(idempotencyRepository.findByIdempotencyKeyForUpdate(any(UUID.class))).thenAnswer(inv ->
                Optional.ofNullable(idempotency.get(inv.<UUID>getArgument(0))));

        when(allowanceRepository.save(any(OfflineAllowance.class))).thenAnswer(inv -> {
            OfflineAllowance allowance = inv.getArgument(0);
            ReflectionTestUtils.setField(allowance, "lockId", UUID.randomUUID());
            allowances.add(allowance);
            return allowance;
        });
        when(allowanceRepository.findUsableByDeviceForUpdate(any(UUID.class),
                any(com.offpay.domain.enums.AllowanceStatus.class), any(Instant.class))).thenAnswer(inv -> {
                    UUID dev = inv.getArgument(0);
                    com.offpay.domain.enums.AllowanceStatus status = inv.getArgument(1);
                    Instant now = inv.getArgument(2);
                    return allowances.stream()
                            .filter(a -> a.getDevice().getDeviceId().equals(dev) && a.getStatus() == status
                                    && a.getExpiresAt().isAfter(now))
                            .sorted(Comparator.comparing(OfflineAllowance::getExpiresAt))
                            .toList();
                });

        when(journalRepository.save(any(JournalEntry.class))).thenAnswer(inv -> {
            JournalEntry journal = inv.getArgument(0);
            ReflectionTestUtils.setField(journal, "journalId", UUID.randomUUID());
            journals.add(journal);
            return journal;
        });
        when(postingRepository.save(any(LedgerPosting.class))).thenAnswer(inv -> {
            LedgerPosting posting = inv.getArgument(0);
            postings.add(posting);
            return posting;
        });
    }
}
