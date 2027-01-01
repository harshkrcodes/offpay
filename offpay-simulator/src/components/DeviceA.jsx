import { useState } from 'react';
import { Badge, Online, Panel } from './ui';

export default function DeviceA({ online, setOnline, allowance, rows, broken, busy, onLock, onSend, onTamper }) {
  const [lock, setLock] = useState('1000');
  const [to, setTo] = useState('ACC-CAROL');
  const [amount, setAmount] = useState('150');
  return (
    <Panel title="Device A: sender" right={<Online on={online} set={setOnline} />}>
      <p className="text-sm">Offline allowance remaining: <b>₹{allowance.toFixed(2)}</b></p>
      <div className="flex gap-2">
        <input className="field" type="number" min="1" value={lock} onChange={(e) => setLock(e.target.value)} aria-label="Allowance amount" />
        <button className="btn whitespace-nowrap" disabled={busy || !online || !(lock > 0)} onClick={() => onLock(Number(lock))}>Lock offline allowance</button>
      </div>
      <div className="flex gap-2">
        <input className="field" value={to} onChange={(e) => setTo(e.target.value)} aria-label="Receiver account" />
        <input className="field" type="number" min="0.01" step="0.01" value={amount} onChange={(e) => setAmount(e.target.value)} aria-label="Payment amount" />
        <button className="btn whitespace-nowrap" disabled={busy || !to || !(amount > 0)} onClick={() => onSend(to, Number(amount))}>Send payment</button>
      </div>
      <h3 className="text-sm font-semibold">SQLite local_tx_queue</h3>
      {!rows.length && <p className="text-sm text-slate-500">Lock an allowance, go offline, then send a payment.</p>}
      <ol className="space-y-0">
        {rows.map((r) => {
          const bad = broken.has(r.local_seq_no);
          return (
            <li key={r.id} className={`border-l-4 py-2 pl-3 text-sm ${bad ? 'border-rose-600 bg-rose-50' : 'border-indigo-600'}`}>
              <div className="flex flex-wrap items-center gap-2">
                <b>#{r.local_seq_no}</b><span>₹{r.amount} to {r.receiver_account_id}</span><Badge s={r.status} />
                <button className="ml-auto text-xs text-rose-700 underline" onClick={() => onTamper(r)}>Tamper row</button>
              </div>
              <code className="block truncate text-xs text-slate-500">{r.prev_tx_hash.slice(0, 12)} → {r.tx_hash.slice(0, 12)}</code>
              {bad && <span className="text-xs font-medium text-rose-700">Hash chain broken: row no longer matches its hash</span>}
            </li>
          );
        })}
      </ol>
    </Panel>
  );
}
