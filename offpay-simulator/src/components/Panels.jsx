import { Badge, Online, Panel } from './ui';

export function DeviceB({ online, setOnline, packets, busy, onForward }) {
  return (
    <Panel title="Device B: relay peer" right={<Online on={online} set={setOnline} />}>
      <p className="text-sm text-slate-600">B holds no decryption key, so it cannot read amount or receiver.</p>
      {!packets.length && <p className="text-sm text-slate-500">Packets appear when A sends while offline.</p>}
      {packets.map((p) => (
        <div key={p.idempotencyKey} className="space-y-1 rounded border border-dashed border-slate-400 p-2">
          <code className="block break-all text-xs text-slate-500">{p.ciphertext.slice(0, 140)}…</code>
          <div className="flex items-center justify-between">
            {p.status ? <Badge s={p.status} /> : <span className="text-xs">From {p.senderDeviceId}</span>}
            <button className="btn" disabled={busy || !online || !!p.status} onClick={() => onForward(p)}>Forward to server</button>
          </div>
        </div>
      ))}
    </Panel>
  );
}

export function DeviceC({ balance, incoming, live }) {
  return (
    <Panel title="Device C: receiver">
      <p className="text-3xl font-semibold">₹{balance.toFixed(2)}</p>
      <p className="text-xs text-slate-500">ACC-CAROL{live && ', starting figure is illustrative (no balance endpoint)'}</p>
      {!incoming.length && <p className="text-sm text-slate-500">No settled payments yet.</p>}
      <ul className="space-y-1 text-sm">
        {incoming.map((n) => <li key={n.key} className="rounded bg-emerald-50 p-2">Received <b>₹{n.amount}</b> from {n.from} via {n.via}</li>)}
      </ul>
    </Panel>
  );
}

export function BankOps({ canSync, counts, items, busy, onSync, onRefresh, onResolve }) {
  return (
    <Panel title="Bank ops and quarantine" right={<button className="btn" disabled={busy || !canSync} onClick={onSync}>Sync now</button>}>
      <div className="grid grid-cols-3 gap-2 text-center text-sm">
        {Object.entries(counts).map(([k, v]) => <div key={k} className="rounded bg-slate-100 p-2"><b className="block text-xl">{v}</b>{k}</div>)}
      </div>
      <button className="text-sm underline" onClick={onRefresh}>Refresh quarantine</button>
      <div className="overflow-x-auto">
        <table className="w-full text-left text-xs">
          <thead><tr><th>Transaction</th><th>Reason</th><th>AI risk</th><th>Status</th><th>Resolve</th></tr></thead>
          <tbody>
            {!items.length && <tr><td colSpan="5" className="py-2 text-slate-500">Nothing quarantined.</td></tr>}
            {items.map((q) => {
              const id = q.quarantineId ?? q.id, status = q.status ?? 'QUARANTINED';
              return (
                <tr key={id} className="border-t align-top">
                  <td className="py-2"><code>{String(q.idempotencyKey ?? id).slice(0, 8)}</code></td>
                  <td>{q.reason ?? q.quarantineReason}</td>
                  <td>{q.riskScore ?? q.aiRiskScore ?? 'n/a'}<br />{q.classification ?? q.aiClassification}</td>
                  <td><Badge s={status} /></td>
                  <td>{status === 'QUARANTINED' && ['DISMISSED', 'REPROCESSED'].map((r) =>
                    <button key={r} className="mr-2 underline" disabled={busy} onClick={() => onResolve(id, r)}>{r === 'DISMISSED' ? 'Dismiss' : 'Reprocess'}</button>)}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </Panel>
  );
}
