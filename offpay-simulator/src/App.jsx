import { useEffect, useRef, useState } from 'react';
import { liveApi, statusOf } from './api';
import { createMockServer } from './mockServer';
import { createLedger, toPayload } from './db/localLedger';
import { buildEnvelope, generateSigningKeys, toPem } from './crypto/clientCrypto';
import DeviceA from './components/DeviceA';
import { BankOps, DeviceB, DeviceC } from './components/Panels';

function Simulator({ mode }) {
  const ctx = useRef(null);
  const [ready, setReady] = useState(false);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState('Starting…');
  const [aOnline, setAOnline] = useState(true);
  const [bOnline, setBOnline] = useState(true);
  const [allowance, setAllowance] = useState(0);
  const [rows, setRows] = useState([]);
  const [broken, setBroken] = useState(new Set());
  const [packets, setPackets] = useState([]);
  const [incoming, setIncoming] = useState([]);
  const [items, setItems] = useState([]);
  const [counts, setCounts] = useState({ settled: 0, duplicate: 0, quarantined: 0 });

  async function init() {
    const api = mode === 'mock' ? await createMockServer() : liveApi;
    const ledger = await createLedger();
    const keys = await generateSigningKeys();
    const server = await api.serverKey();
    const deviceId = 'DEV-A-' + crypto.randomUUID().slice(0, 8);
    await api.register({ deviceId, accountId: 'ACC-ALICE', publicKeyPem: await toPem(keys.publicKey), keyAlgorithm: 'RSA' });
    ctx.current = { api, ledger, keys, deviceId, ttl: null, pem: server.publicKeyPem ?? server.publicKey };
    setReady(true);
    setMsg(`${deviceId} registered. Server key ${String(server.fingerprint).slice(0, 16)}…`);
  }
  useEffect(() => { init().catch((e) => setMsg(e.message)); }, []);

  async function refresh() {
    const { ledger } = ctx.current;
    setRows(ledger.rows());
    setBroken(await ledger.brokenRows());
  }
  async function run(fn) {
    setBusy(true);
    try { await fn(); await refresh(); setItems(await ctx.current.api.quarantine()); }
    catch (e) { setMsg(e.message); }
    finally { setBusy(false); }
  }
  const seal = (row) => buildEnvelope(toPayload(row), ctx.current.keys.privateKey, ctx.current.pem);

  function record(row, status, via) {
    const key = status.toLowerCase();
    setCounts((c) => (key in c ? { ...c, [key]: c[key] + 1 } : c));
    if (status === 'SETTLED' && row) setIncoming((list) => row.receiver_account_id !== 'ACC-CAROL' || list.some((n) => n.key === row.idempotency_key)
      ? list : [{ key: row.idempotency_key, amount: row.amount, from: row.sender_device_id, via }, ...list]);
  }

  const lock = (amount) => run(async () => {
    const { api, deviceId } = ctx.current;
    await api.lock({ accountId: 'ACC-ALICE', deviceId, amount, ttlMinutes: 60 });
    ctx.current.ttl = new Date(Date.now() + 3600000).toISOString();
    setAllowance((a) => a + amount);
    setMsg('Allowance locked for 60 minutes.');
  });

  const send = (to, amount) => run(async () => {
    const { api, ledger, deviceId, ttl } = ctx.current;
    if (!ttl || new Date(ttl) < new Date()) throw new Error('Lock an offline allowance first.');
    if (amount > allowance) throw new Error('Amount exceeds the remaining allowance.');
    const row = await ledger.append({
      sender_device_id: deviceId, receiver_account_id: to, amount: amount.toFixed(2),
      idempotency_key: crypto.randomUUID(), nonce: crypto.randomUUID(), ttl_expires_at: ttl,
    }, seal);
    setAllowance((a) => a - amount);
    const env = JSON.parse(row.envelope_json);
    if (!aOnline) { setPackets((p) => [...p, env]); setMsg('Queued locally and handed to relay B.'); return; }
    const status = statusOf(await api.execute(env));
    ledger.setStatus(row.local_seq_no, status);
    record(row, status, 'direct');
    setMsg(`Server answered ${status}.`);
  });

  const forward = (packet) => run(async () => {
    const status = statusOf(await ctx.current.api.relay(packet, 'DEV-B-RELAY'));
    setPackets((list) => list.map((p) => (p.idempotencyKey === packet.idempotencyKey ? { ...p, status } : p)));
    // A has not heard back, so its row stays PENDING until it syncs.
    record(ctx.current.ledger.rows().find((r) => r.idempotency_key === packet.idempotencyKey), status, 'relay B');
    setMsg(`Relay forwarded: ${status}.`);
  });

  const sync = () => run(async () => {
    const { api, ledger } = ctx.current;
    const pending = ledger.rows().filter((r) => r.status === 'PENDING');
    if (!pending.length) return setMsg('No pending rows to sync.');
    // Re-seal from current columns while keeping the stored hashes, as a tampering device would.
    const batch = [];
    for (const r of pending) batch.push({ envelope: await seal(r), localSeqNo: r.local_seq_no, prevTxHash: r.prev_tx_hash, txHash: r.tx_hash });
    const res = await api.syncBatch(batch);
    const results = Array.isArray(res) ? res : res.results ?? res.items;
    if (!results) return setMsg('Unrecognised sync response: ' + JSON.stringify(res).slice(0, 200));
    pending.forEach((r, i) => {
      const hit = results.find((x) => x.idempotencyKey === r.idempotency_key) ?? results[i];
      const status = statusOf(hit);
      ledger.setStatus(r.local_seq_no, status);
      record(r, status, 'batch sync');
    });
    setMsg(`Synced ${pending.length} row(s).`);
  });

  const tamper = (row) => run(async () => {
    ctx.current.ledger.tamperRow(row.local_seq_no, Number(row.amount) * 10);
    setMsg(`Row #${row.local_seq_no} amount multiplied by 10 without rehashing.`);
  });
  const resolve = (id, r) => run(() => ctx.current.api.resolve(id, r));
  const off = busy || !ready;
  const balance = 500 + incoming.reduce((s, n) => s + Number(n.amount), 0);

  return (
    <>
      <p role="status" className="px-4 py-2 text-sm text-slate-700">{msg}</p>
      <main className="grid gap-4 px-4 pb-6 lg:grid-cols-2">
        <DeviceA online={aOnline} setOnline={setAOnline} allowance={allowance} rows={rows} broken={broken} busy={off} onLock={lock} onSend={send} onTamper={tamper} />
        <DeviceB online={bOnline} setOnline={setBOnline} packets={packets} busy={off} onForward={forward} />
        <DeviceC balance={balance} incoming={incoming} live={mode === 'live'} />
        <BankOps canSync={ready && aOnline} counts={counts} items={items} busy={off} onSync={sync} onRefresh={() => run(async () => {})} onResolve={resolve} />
      </main>
    </>
  );
}

export default function App() {
  const [mode, setMode] = useState('mock');
  return (
    <>
      <nav className="flex flex-wrap items-center justify-between gap-2 bg-indigo-950 px-4 py-3 text-white">
        <h1 className="text-lg font-semibold">OffPay simulator</h1>
        <label className="text-sm">Backend mode{' '}
          <select className="rounded bg-white px-2 py-1 text-slate-900" value={mode} onChange={(e) => setMode(e.target.value)}>
            <option value="live">Live (localhost:8080)</option><option value="mock">Mock demo</option>
          </select>
        </label>
      </nav>
      <Simulator key={mode} mode={mode} />
    </>
  );
}
