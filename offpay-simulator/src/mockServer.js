import { generateServerKeys, openEnvelope, sha256Hex, toPem } from './crypto/clientCrypto';
import { computeTxHash } from './db/localLedger';

export async function createMockServer() {
  const keys = await generateServerKeys();
  const publicKeyPem = await toPem(keys.publicKey);
  const devices = {}, allowances = {}, seen = new Set(), quarantine = [];

  async function settle(env) {
    const p = await openEnvelope(env, keys.privateKey, devices[env.senderDeviceId]);
    const expected = await computeTxHash({
      prev_tx_hash: p.prevTxHash, local_seq_no: p.localSeqNo, sender_device_id: p.senderDeviceId,
      receiver_account_id: p.receiverAccountId, amount: p.amount, idempotency_key: p.idempotencyKey,
      nonce: p.nonce, ttl_expires_at: p.ttlExpiresAt,
    });
    const reason = expected !== p.txHash ? 'HASH_MISMATCH'
      : seen.has(p.idempotencyKey) ? null
      : new Date(p.ttlExpiresAt) < new Date() ? 'TTL_EXPIRED'
      : Number(p.amount) > (allowances[p.senderDeviceId] ?? 0) ? 'ALLOWANCE_EXCEEDED' : null;
    if (reason) {
      if (!quarantine.some((q) => q.idempotencyKey === p.idempotencyKey)) quarantine.push({
        quarantineId: crypto.randomUUID(), idempotencyKey: p.idempotencyKey, amount: p.amount, reason, status: 'QUARANTINED',
        riskScore: reason === 'HASH_MISMATCH' ? 0.96 : 0.6,
        classification: reason === 'HASH_MISMATCH' ? 'LEDGER_TAMPERING (mock)' : 'POLICY_VIOLATION (mock)',
      });
      return { idempotencyKey: p.idempotencyKey, status: 'QUARANTINED' };
    }
    if (seen.has(p.idempotencyKey)) return { idempotencyKey: p.idempotencyKey, status: 'DUPLICATE' };
    seen.add(p.idempotencyKey);
    allowances[p.senderDeviceId] -= Number(p.amount);
    return { idempotencyKey: p.idempotencyKey, status: 'SETTLED' };
  }

  return {
    serverKey: async () => ({ publicKeyPem, fingerprint: await sha256Hex(publicKeyPem) }),
    register: async (d) => { devices[d.deviceId] = d.publicKeyPem; },
    lock: async (a) => { allowances[a.deviceId] = (allowances[a.deviceId] ?? 0) + a.amount; },
    execute: (env) => settle(env),
    relay: (env) => settle(env),
    syncBatch: async (items) => { const results = []; for (const i of items) results.push(await settle(i.envelope)); return { results }; },
    quarantine: async () => quarantine.map((q) => ({ ...q })),
    resolve: async (id, resolution) => { quarantine.find((q) => q.quarantineId === id).status = resolution; },
  };
}
