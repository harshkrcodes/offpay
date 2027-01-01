package com.offpay.settlement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.crypto.HybridCryptoService;
import com.offpay.crypto.PayloadHasher;
import com.offpay.device.DeviceKeyService;
import com.offpay.domain.Money;
import com.offpay.domain.entity.Account;
import com.offpay.domain.entity.IdempotencyRecord;
import com.offpay.domain.entity.JournalEntry;
import com.offpay.domain.entity.LedgerPosting;
import com.offpay.domain.entity.OfflineAllowance;
import com.offpay.domain.entity.RegisteredDevice;
import com.offpay.domain.enums.AllowanceStatus;
import com.offpay.domain.enums.TxType;
import com.offpay.exception.CryptoException;
import com.offpay.exception.CurrencyMismatchException;
import com.offpay.exception.DuplicateIdempotencyException;
import com.offpay.exception.DuplicateNonceException;
import com.offpay.exception.EnvelopeExpiredException;
import com.offpay.exception.IdempotencyConflictException;
import com.offpay.exception.InvalidPayloadException;
import com.offpay.exception.InvalidSignatureException;
import com.offpay.exception.OfflineAllowanceException;
import com.offpay.exception.SettlementInProgressException;
import com.offpay.ledger.AccountLocker;
import com.offpay.ledger.SystemAccountService;
import com.offpay.repository.IdempotencyRecordRepository;
import com.offpay.repository.JournalEntryRepository;
import com.offpay.repository.LedgerPostingRepository;
import com.offpay.repository.OfflineAllowanceRepository;
import com.offpay.repository.RegisteredDeviceRepository;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Atomic offline-payment settlement. Everything below runs in ONE database transaction: any exception
 * rolls back the idempotency claim, nonce advance, balance changes and ledger rows together.
 *
 * <p>Order of operations:
 * <ol>
 *   <li>TTL check, decrypt (AES-GCM / RSA-OAEP), RSA-PSS signature verification (no locks, no entity loads).</li>
 *   <li>Lock the sender device row (FOR UPDATE) - serialises all payments of one device.</li>
 *   <li>Idempotency claim ({@code INSERT ... ON CONFLICT DO NOTHING}); duplicates return the cached
 *       result, mismatching payloads are rejected; then strict nonce guard {@code nonce > lastSeenNonce}.</li>
 *   <li>Lock allowance, then sender/receiver/escrow accounts (single ordered statement).</li>
 *   <li>Double-entry posting: DEBIT escrow / CREDIT receiver, journal P2P_SETTLEMENT, record -> SETTLED.</li>
 * </ol>
 * Lock order is always device &rarr; allowance &rarr; accounts, matching {@code OfflineAllowanceService}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementService {

    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    private final HybridCryptoService cryptoService;
    private final DeviceKeyService deviceKeyService;
    private final RegisteredDeviceRepository deviceRepository;
    private final IdempotencyRecordRepository idempotencyRepository;
    private final OfflineAllowanceRepository allowanceRepository;
    private final JournalEntryRepository journalRepository;
    private final LedgerPostingRepository postingRepository;
    private final SystemAccountService systemAccounts;
    private final AccountLocker accountLocker;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final SettlementProperties properties;

    @Transactional
    public SettlementResponse execute(ExecuteSettlementRequest request) {
        EncryptedPaymentEnvelope envelope = request.envelope();
        if (envelope == null) {
            throw new CryptoException("MALFORMED_ENVELOPE", "Envelope is missing");
        }
        Instant now = clock.instant();

        // ---- 1. TTL, integrity, authenticity (nothing is locked yet) ----
        if (envelope.ttlExpiresAtEpochMs() <= now.toEpochMilli()) {
            throw new EnvelopeExpiredException(envelope.ttlExpiresAtEpochMs());
        }
        byte[] payloadBytes = cryptoService.open(envelope);
        deviceKeyService.verifyEnvelopeSignature(envelope, payloadBytes);
        SettlementPayload payload = parsePayload(payloadBytes);
        BigDecimal amount = Money.normalize(payload.amount());
        String payloadHash = PayloadHasher.sha256Hex(payloadBytes);
        UUID idempotencyKey = envelope.idempotencyKey();

        // ---- 2a. Device row lock: serialises concurrent payments (and duplicates) of this device ----
        RegisteredDevice device = deviceRepository.findByIdForUpdate(envelope.senderDeviceId())
                .orElseThrow(() -> new InvalidSignatureException("Unknown or inactive device"));
        if (!device.isActive()) {
            throw new InvalidSignatureException("Unknown or inactive device");
        }
        if (!device.getAccount().getId().equals(payload.senderAccountId())) {
            throw new InvalidPayloadException("SENDER_ACCOUNT_MISMATCH",
                    "Sender account does not belong to the signing device");
        }
        String currency = payload.currency();
        if (!currency.equals(device.getAccount().getCurrency())) {
            throw new CurrencyMismatchException(currency);
        }

        // ---- 2b. Idempotency claim; duplicates short-circuit BEFORE the nonce guard ----
        int claimed = idempotencyRepository.claim(idempotencyKey, device.getDeviceId(), envelope.nonce(),
                payloadHash, Instant.ofEpochMilli(envelope.ttlExpiresAtEpochMs())
                        .plus(properties.idempotencyRetention()));
        if (claimed == 0) {
            return resolveExisting(envelope, payloadHash);
        }

        // ---- 2c. Nonce guard: strictly increasing per device (also unique (device, nonce) in the DB) ----
        device.advanceNonce(envelope.nonce());

        // ---- 3. Pessimistic locks: allowance, then accounts ----
        OfflineAllowance allowance = selectAllowance(device.getDeviceId(), payload.senderAccountId(), amount, now);
        UUID escrowId = systemAccounts.ensureEscrowAccountId(currency);
        Map<UUID, Account> accounts = accountLocker.lockAll(
                List.of(payload.senderAccountId(), payload.receiverAccountId(), escrowId));
        Account sender = accounts.get(payload.senderAccountId());
        Account receiver = accounts.get(payload.receiverAccountId());
        Account escrow = accounts.get(escrowId);
        if (!currency.equals(receiver.getCurrency())) {
            throw new CurrencyMismatchException(currency);
        }

        // ---- 4. Double-entry posting ----
        allowance.consume(amount, now);
        sender.consumeOfflineReserve(amount);
        escrow.debit(amount);
        receiver.credit(amount);

        JournalEntry journal = journalRepository.save(JournalEntry.builder()
                .idempotencyKey(idempotencyKey)
                .txType(TxType.P2P_SETTLEMENT)
                .sender(sender)
                .receiver(receiver)
                .currency(currency)
                .build());
        postingRepository.save(LedgerPosting.debit(journal, escrow, amount, escrow.getAvailableBalance()));
        postingRepository.save(LedgerPosting.credit(journal, receiver, amount, receiver.getAvailableBalance()));

        SettlementResponse response = new SettlementResponse(SettlementResponse.SETTLED, journal.getJournalId(),
                idempotencyKey, device.getDeviceId(), sender.getId(), receiver.getId(), amount, currency,
                envelope.nonce(), now, false);
        IdempotencyRecord record = idempotencyRepository.findByIdempotencyKeyForUpdate(idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Claimed idempotency record vanished: " + idempotencyKey));
        record.markSettled(journal, 200, serialize(response));

        log.info("Settled {} {} sender={} receiver={} journal={} nonce={} mode={} relayPeer={}", amount, currency,
                sender.getId(), receiver.getId(), journal.getJournalId(), envelope.nonce(),
                request.effectiveDeliveryMode(), request.relayPeerId());
        return response;
    }

    // ------------------------------------------------------------------ helpers

    /** Reached only when the claim inserted nothing: the key, or the (device, nonce) pair, already exists. */
    private SettlementResponse resolveExisting(EncryptedPaymentEnvelope envelope, String payloadHash) {
        Optional<IdempotencyRecord> existing = idempotencyRepository.findById(envelope.idempotencyKey());
        if (existing.isEmpty()) {
            // The key is new, so the conflict was on (sender_device_id, tx_nonce): a replayed nonce.
            throw new DuplicateNonceException(envelope.senderDeviceId(), envelope.nonce());
        }
        IdempotencyRecord record = existing.get();
        boolean sameDevice = record.getSenderDevice().getDeviceId().equals(envelope.senderDeviceId());
        if (!sameDevice || !record.getPayloadSha256().equals(payloadHash)) {
            throw new IdempotencyConflictException(envelope.idempotencyKey());
        }
        return switch (record.getStatus()) {
            case SETTLED -> replay(record);
            case PROCESSING -> throw new SettlementInProgressException(envelope.idempotencyKey());
            case FAILED -> throw new DuplicateIdempotencyException(envelope.idempotencyKey());
        };
    }

    private SettlementResponse replay(IdempotencyRecord record) {
        try {
            return objectMapper.readValue(record.getResponseBody(), SettlementResponse.class).asReplay();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored settlement response is unreadable for key "
                    + record.getIdempotencyKey(), e);
        }
    }

    private OfflineAllowance selectAllowance(UUID deviceId, UUID senderAccountId, BigDecimal amount, Instant now) {
        List<OfflineAllowance> usable = allowanceRepository
                .findUsableByDeviceForUpdate(deviceId, AllowanceStatus.ACTIVE, now).stream()
                .filter(a -> a.getAccount().getId().equals(senderAccountId))
                .toList();
        if (usable.isEmpty()) {
            throw OfflineAllowanceException.unavailable(deviceId);
        }
        return usable.stream()
                .filter(a -> a.getRemainingAmount().compareTo(amount) >= 0)
                .findFirst()
                .orElseThrow(() -> OfflineAllowanceException.insufficient(deviceId));
    }

    private SettlementPayload parsePayload(byte[] bytes) {
        SettlementPayload payload;
        try {
            payload = objectMapper.readValue(bytes, SettlementPayload.class);
        } catch (IOException e) {
            throw new InvalidPayloadException("MALFORMED_PAYLOAD", "Payment payload is not valid JSON");
        }
        if (payload == null || payload.senderAccountId() == null || payload.receiverAccountId() == null
                || payload.amount() == null || payload.currency() == null) {
            throw new InvalidPayloadException("MALFORMED_PAYLOAD", "Payment payload is missing required fields");
        }
        if (payload.senderAccountId().equals(payload.receiverAccountId())) {
            throw new InvalidPayloadException("INVALID_PARTIES", "Sender and receiver must differ");
        }
        if (!CURRENCY.matcher(payload.currency()).matches()) {
            throw new InvalidPayloadException("INVALID_CURRENCY", "Currency must be an upper-case ISO-4217 code");
        }
        Money.requirePositive(payload.amount());
        return payload;
    }

    private String serialize(SettlementResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to serialise settlement response", e);
        }
    }
}
