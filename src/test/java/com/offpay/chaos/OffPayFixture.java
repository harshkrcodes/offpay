package com.offpay.chaos;

import com.offpay.crypto.DeviceKeyService;
import com.offpay.crypto.HybridCryptoService;
import com.offpay.domain.Account;
import com.offpay.domain.RegisteredDevice;
import com.offpay.dto.EncryptedPaymentEnvelope;
import com.offpay.dto.PaymentPayload;
import com.offpay.repository.AccountRepository;
import com.offpay.repository.RegisteredDeviceRepository;
import com.offpay.service.BatchSyncService;
import com.offpay.service.OfflineAllowanceService;
import com.offpay.service.RelayService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * THE ONLY FILE THAT TOUCHES YOUR CODE. Every "ALIGN" marks an assumed
 * package, signature, table or column name.
 */
@TestComponent
class OffPayFixture {

    static final String GENESIS = "0".repeat(64);   // ALIGN

    @Autowired AccountRepository accounts;
    @Autowired RegisteredDeviceRepository devices;
    @Autowired OfflineAllowanceService allowances;
    @Autowired HybridCryptoService crypto;
    @Autowired DeviceKeyService deviceKeys;
    @Autowired RelayService relay;
    @Autowired BatchSyncService batchSync;
    @Autowired JdbcTemplate jdbc;

    record Sender(UUID accountId, UUID deviceId, KeyPair keys) {}

    record Packet(EncryptedPaymentEnvelope envelope, String txHash) {}

    // ---------- setup ----------

    UUID account(String balance) {
        // ALIGN: factory / constructor
        return accounts.saveAndFlush(Account.create("user-" + UUID.randomUUID(), new BigDecimal(balance))).getId();
    }

    Sender sender(String balance, String allowance) {
        UUID accountId = account(balance);
        UUID deviceId = UUID.randomUUID();
        KeyPair keys = rsa();
        String publicKey = Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
        devices.saveAndFlush(RegisteredDevice.register(deviceId, accountId, publicKey));   // ALIGN
        allowances.lockAllowance(accountId, deviceId, new BigDecimal(allowance));          // ALIGN
        return new Sender(accountId, deviceId, keys);
    }

    PacketBuilder payment(Sender from, UUID to) {
        return new PacketBuilder(from, to);
    }

    final class PacketBuilder {
        private final Sender from;
        private final UUID to;
        private String amount = "100.00";
        private String tamperedAmount;
        private String previousHash = GENESIS;
        private String key = UUID.randomUUID().toString();
        private long nonce = 1;
        private Duration ttl = Duration.ofMinutes(10);

        private PacketBuilder(Sender from, UUID to) {
            this.from = from;
            this.to = to;
        }

        PacketBuilder amount(String v) { amount = v; return this; }
        PacketBuilder nonce(long v) { nonce = v; return this; }
        PacketBuilder ttl(Duration v) { ttl = v; return this; }
        PacketBuilder after(Packet p) { previousHash = p.txHash(); return this; }
        /** Changes the amount AFTER hashing; signature and encryption stay valid. */
        PacketBuilder tamperAmount(String v) { tamperedAmount = v; return this; }

        Packet build() {
            UUID txId = UUID.randomUUID();
            long expires = System.currentTimeMillis() + ttl.toMillis();
            // ALIGN: must match your canonical hash input exactly
            String hash = sha256(String.join("|", txId.toString(), from.accountId().toString(),
                    to.toString(), new BigDecimal(amount).toPlainString(),
                    Long.toString(nonce), Long.toString(expires), previousHash));
            BigDecimal sent = new BigDecimal(tamperedAmount != null ? tamperedAmount : amount);
            // ALIGN: payload shape, signing and encryption
            PaymentPayload payload = new PaymentPayload(txId, from.accountId(), to, from.deviceId(),
                    sent, nonce, expires, previousHash, hash);
            String signature = deviceKeys.sign(payload, from.keys().getPrivate());
            return new Packet(crypto.encrypt(payload, signature, key, nonce), hash);
        }
    }

    // ---------- actions ----------

    Outcome submit(Packet p) {
        try {
            return Outcome.from(relay.relay(p.envelope()).status().toString());   // ALIGN
        } catch (RuntimeException e) {
            Outcome o = Outcome.from(e.getClass().getSimpleName());
            if (o == Outcome.ERROR) e.printStackTrace();
            return o;
        }
    }

    void sync(List<Packet> batch) {
        batchSync.sync(batch.stream().map(Packet::envelope).toList());   // ALIGN
    }

    // ---------- DB probes (ALIGN table and column names) ----------

    BigDecimal balance(UUID accountId) {
        return jdbc.queryForObject("select balance from accounts where id = ?", BigDecimal.class, accountId);
    }

    BigDecimal lockedCap(UUID accountId) {
        return jdbc.queryForObject("select offline_locked_cap from accounts where id = ?", BigDecimal.class, accountId);
    }

    long journalCount(UUID senderId) {
        return jdbc.queryForObject("select count(*) from journal_entries where sender_account_id = ?", Long.class, senderId);
    }

    long quarantineCount(UUID senderId) {
        return jdbc.queryForObject("select count(*) from quarantined_transactions where sender_account_id = ?", Long.class, senderId);
    }

    long postingCount(UUID senderId) {
        return jdbc.queryForObject("""
                select count(*) from ledger_postings p join journal_entries j on j.id = p.journal_entry_id
                where j.sender_account_id = ?""", Long.class, senderId);
    }

    /** Assumes signed amounts. With DEBIT/CREDIT columns, negate debits with CASE. */
    BigDecimal ledgerSum() {
        return jdbc.queryForObject("select coalesce(sum(amount), 0) from ledger_postings", BigDecimal.class);
    }

    long unbalancedJournals() {
        return jdbc.queryForObject("""
                select count(*) from (select journal_entry_id from ledger_postings
                group by journal_entry_id having sum(amount) <> 0) x""", Long.class);
    }

    /** Any commit that would drive the cap negative now fails and shows up as ERROR. */
    void forbidNegativeCap() {
        jdbc.execute("alter table accounts drop constraint if exists chaos_cap_non_negative");
        jdbc.execute("alter table accounts add constraint chaos_cap_non_negative check (offline_locked_cap >= 0)");
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            return g.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
