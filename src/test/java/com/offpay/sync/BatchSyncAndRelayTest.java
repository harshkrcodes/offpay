package com.offpay.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.offpay.audit.AuditArchiveService;
import com.offpay.crypto.EncryptedPaymentEnvelope;
import com.offpay.integration.QuarantineStore;
import com.offpay.integration.SettlementGateway;
import com.offpay.quarantine.HeuristicTriageService;
import com.offpay.quarantine.QuarantineCase;
import com.offpay.quarantine.QuarantineService;
import com.offpay.quarantine.QuarantineTriageService.Classification;
import com.offpay.relay.RelayPacketRequest;
import com.offpay.relay.RelayService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BatchSyncAndRelayTest {

    private static final UUID DEVICE_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final SettlementGateway settlement = mock(SettlementGateway.class);
    private final QuarantineStore store = mock(QuarantineStore.class);
    private final AuditArchiveService archive = mock(AuditArchiveService.class);
    private final QuarantineService quarantine = new QuarantineService(
            store, archive, new HeuristicTriageService(), new ObjectMapper());

    @BeforeEach
    void setUp() {
        when(archive.archiveQuarantinedPacket(any(), anyString())).thenReturn("quarantine/key.json");
        when(settlement.settle(any(), anyString())).thenReturn(new SettlementGateway.Outcome(
                SettlementGateway.Status.SETTLED, "tx-1", SettlementGateway.Rejection.NONE, null));
    }

    @Test
    void relayedPacketSettlesWithoutExposingBalances() throws Exception {
        var response = new RelayService(settlement, quarantine)
                .receive(new RelayPacketRequest(envelope(1, 60_000), "peer-9"));

        assertEquals("SETTLED", response.status());
        assertEquals("tx-1", response.transactionId());
        assertFalse(new ObjectMapper().writeValueAsString(response)
                .toLowerCase().contains("balance"));
        verify(settlement).settle(any(), eq("PEER_RELAY"));
        verify(archive, never()).archiveQuarantinedPacket(any(), anyString());
    }

    @Test
    void tamperedPacketIsIsolatedAndValidOnesSettleInOrder() {
        SyncPacketItem first = item(envelope(1, 60_000), 1, "GENESIS");
        SyncPacketItem second = item(envelope(2, 60_000), 2, first.txHash());
        SyncPacketItem third = item(envelope(3, 60_000), 3, second.txHash());
        SyncPacketItem tampered = new SyncPacketItem(
                third.envelope(), 3, third.prevTxHash(), "0".repeat(64));

        var response = new BatchSyncService(settlement, quarantine)
                .sync(List.of(tampered, second, first));

        assertEquals(2, response.settledCount());
        assertEquals(1, response.quarantinedCount());
        assertEquals("HASH_MISMATCH", response.items().get(2).reason());
        var order = ArgumentCaptor.forClass(EncryptedPaymentEnvelope.class);
        verify(settlement, times(2)).settle(order.capture(), eq("BATCH_SYNC"));
        assertEquals(List.of(first.envelope(), second.envelope()), order.getAllValues());
        verify(archive).archiveQuarantinedPacket(any(), anyString());
        verify(settlement, never()).markQuarantined(any());
    }

    @Test
    void expiredPacketIsQuarantinedWithTriage() {
        SyncPacketItem expired = item(envelope(1, -1_000), 1, "GENESIS");

        var response = new BatchSyncService(settlement, quarantine).sync(List.of(expired));

        assertEquals(1, response.quarantinedCount());
        var saved = ArgumentCaptor.forClass(QuarantineCase.class);
        verify(store, times(2)).save(saved.capture());
        QuarantineCase last = saved.getValue();
        assertEquals("quarantine/key.json", last.s3ArchiveKey());
        assertEquals(20, last.triage().riskScore());
        assertEquals(Classification.BENIGN_NETWORK_DELAY, last.triage().aiClassification());
        assertNotNull(last.triage().aiRecommendedAction());
        assertNotNull(last.triage().aiRationale());
        verify(settlement).markQuarantined(expired.envelope());
        verify(settlement, never()).settle(any(), anyString());
    }

    private static SyncPacketItem item(EncryptedPaymentEnvelope e, long seq, String prev) {
        return new SyncPacketItem(e, seq, prev, HashChain.compute(e, seq, prev));
    }

    private static EncryptedPaymentEnvelope envelope(long nonce, long ttlOffsetMs) {
        UUID key = UUID.nameUUIDFromBytes(("key-" + nonce).getBytes(StandardCharsets.UTF_8));
        return new EncryptedPaymentEnvelope(1, DEVICE_ID, key, nonce,
                System.currentTimeMillis() + ttlOffsetMs, "a2V5", "aXY=", "Y3Q=", "c2ln");
    }
}