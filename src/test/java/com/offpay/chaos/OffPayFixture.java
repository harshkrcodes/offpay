package com.offpay.chaos;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.offpay.allowance.LockOfflineAllowanceRequest;
import com.offpay.allowance.OfflineAllowanceService;
import com.offpay.crypto.CanonicalBytes;
import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.crypto.HybridCryptoService;
import com.offpay.crypto.ServerKeyProvider;
import com.offpay.domain.entity.Account;
import com.offpay.domain.entity.RegisteredDevice;
import com.offpay.domain.enums.KeyAlgorithm;
import com.offpay.relay.RelayPacketRequest;
import com.offpay.relay.RelayService;
import com.offpay.repository.AccountRepository;
import com.offpay.repository.RegisteredDeviceRepository;
import com.offpay.settlement.SettlementPayload;
import com.offpay.sync.BatchSyncService;
import com.offpay.sync.HashChain;
import com.offpay.sync.SyncPacketItem;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

@TestComponent
class OffPayFixture {

    static final String GENESIS = "0".repeat(64);
    private static final String CURRENCY = "INR";

    @Autowired AccountRepository accounts;
    @Autowired RegisteredDeviceRepository devices;
    @Autowired OfflineAllowanceService allowances;
    @Autowired HybridCryptoService crypto;
    @Autowired ServerKeyProvider serverKeys;
    @Autowired RelayService relay;
    @Autowired BatchSyncService batchSync;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;

    record Sender(UUID accountId, UUID deviceId, KeyPair keys) {}

    record Packet(EncryptedPaymentEnvelope envelope, long localSeqNo, String prevTxHash, String txHash) {}

    // ---------- setup ----------

    UUID account(String balance) {
        Account acc = Account.builder()
                .handle("user-" + UUID.randomUUID().toString().substring(0, 8))
                .currency(CURRENCY)
                .availableBalance(new BigDecimal(balance))
                .build();
        return accounts.saveAndFlush(acc).getId();
    }

    Sender sender(String balance, String allowance) {
        UUID accountId = account(balance);
        Account acc = accounts.findById(accountId).orElseThrow();
        UUID deviceId = UUID.randomUUID();
        KeyPair keys = rsa();
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(keys.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
        KeyAlgorithm algo = Arrays.stream(KeyAlgorithm.values())
                .filter(k -> k.name().contains("RSA"))
                .findFirst()
                .orElse(KeyAlgorithm.values()[0]);
        devices.saveAndFlush(RegisteredDevice.builder()
                .deviceId(deviceId)
                .account(acc)
                .publicKeyPem(pem)
                .keyAlgorithm(algo)
                .build());
        allowances.lockAllowance(new LockOfflineAllowanceRequest(
                accountId, deviceId, new BigDecimal(allowance), 60));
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
        private UUID key = UUID.randomUUID();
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
        PacketBuilder tamperAmount(String v) { tamperedAmount = v; return this; }

        Packet build() {
            try {
                long expires = System.currentTimeMillis() + ttl.toMillis();
                BigDecimal sent = new BigDecimal(tamperedAmount != null ? tamperedAmount : amount);
                SettlementPayload payload = new SettlementPayload(
                        from.accountId(), to, sent, CURRENCY);
                byte[] payloadBytes = objectMapper.writeValueAsBytes(payload);
                byte[] signingInput = CanonicalBytes.signingInput(
                        payloadBytes, key, nonce, expires);
                String signatureB64 = signRsaPss(signingInput, from.keys().getPrivate());
                EncryptedPaymentEnvelope envelope = crypto.seal(
                        payloadBytes, from.deviceId(), key, nonce, expires,
                        signatureB64, serverKeys.getPublicKey());
                String txHash = HashChain.compute(envelope, nonce, previousHash);
                if (tamperedAmount != null) {
                    txHash = "tampered-" + txHash.substring(9);
                }
                return new Packet(envelope, nonce, previousHash, txHash);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to build test packet", e);
            }
        }
    }

    // ---------- actions ----------

    Outcome submit(Packet p) {
        try {
            return Outcome.from(relay.receive(new RelayPacketRequest(p.envelope(), "chaos-peer-1")).status());
        } catch (RuntimeException e) {
            Outcome o = Outcome.from(e.getClass().getSimpleName());
            if (o == Outcome.ERROR) e.printStackTrace();
            return o;
        }
    }

    void sync(List<Packet> batch) {
        batchSync.sync(batch.stream()
                .map(p -> new SyncPacketItem(p.envelope(), p.localSeqNo(), p.prevTxHash(), p.txHash()))
                .toList());
    }

    // ---------- DB probes ----------

    BigDecimal balance(UUID accountId) {
        return jdbc.queryForObject("select available_balance from accounts where id = ?", BigDecimal.class, accountId);
    }

    BigDecimal lockedCap(UUID accountId) {
        return jdbc.queryForObject("select offline_locked_cap from accounts where id = ?", BigDecimal.class, accountId);
    }

    long journalCount(UUID senderId) {
        return jdbc.queryForObject(
                "select count(*) from journal_entries where sender_account_id = ? and tx_type = 'P2P_SETTLEMENT'",
                Long.class, senderId);
    }

    long quarantineCount(UUID senderId) {
        return jdbc.queryForObject("""
                select count(*) from quarantined_transactions q
                join registered_devices d on d.device_id = q.sender_device_id
                where d.account_id = ?""", Long.class, senderId);
    }

    long postingCount(UUID senderId) {
        return jdbc.queryForObject("""
                select count(*) from ledger_postings p join journal_entries j on j.journal_id = p.journal_entry_id
                where j.sender_account_id = ? and j.tx_type = 'P2P_SETTLEMENT'""", Long.class, senderId);
    }

    BigDecimal ledgerSum() {
        return jdbc.queryForObject("select coalesce(sum(amount), 0) from ledger_postings", BigDecimal.class);
    }

    long unbalancedJournals() {
        return jdbc.queryForObject("""
                select count(*) from (select journal_entry_id from ledger_postings
                group by journal_entry_id having sum(amount) <> 0) x""", Long.class);
    }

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

    private static String signRsaPss(byte[] input, PrivateKey privateKey) throws Exception {
        Signature sig = Signature.getInstance("RSASSA-PSS");
        sig.setParameter(new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1));
        sig.initSign(privateKey);
        sig.update(input);
        return Base64.getEncoder().encodeToString(sig.sign());
    }
}