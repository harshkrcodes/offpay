import initSqlJs from 'sql.js';
import wasmUrl from 'sql.js/dist/sql-wasm.wasm?url';
import { sha256Hex } from '../crypto/clientCrypto';

export const GENESIS = '0'.repeat(64);
// ADJUST to match the canonical string your Java backend hashes.
export const computeTxHash = (r) => sha256Hex([
  r.prev_tx_hash, r.local_seq_no, r.sender_device_id, r.receiver_account_id,
  Number(r.amount).toFixed(2), r.idempotency_key, r.nonce, r.ttl_expires_at,
].join('|'));

let sqlPromise;
export async function createLedger() {
  sqlPromise ??= initSqlJs({ locateFile: () => wasmUrl });
  const db = new (await sqlPromise).Database();
  db.run(`CREATE TABLE local_tx_queue (
    id INTEGER PRIMARY KEY AUTOINCREMENT, local_seq_no INTEGER UNIQUE, sender_device_id TEXT,
    receiver_account_id TEXT, amount TEXT, idempotency_key TEXT UNIQUE, nonce TEXT,
    ttl_expires_at TEXT, prev_tx_hash TEXT, tx_hash TEXT, envelope_json TEXT, status TEXT)`);

  const rows = () => {
    const stmt = db.prepare('SELECT * FROM local_tx_queue ORDER BY local_seq_no');
    const out = [];
    while (stmt.step()) out.push(stmt.getAsObject());
    stmt.free();
    return out;
  };

  return {
    rows,
    // seal(row) returns the encrypted envelope for the hashed row.
    async append(tx, seal) {
      const last = rows().at(-1);
      const row = { ...tx, local_seq_no: (last?.local_seq_no ?? 0) + 1, prev_tx_hash: last?.tx_hash ?? GENESIS };
      row.tx_hash = await computeTxHash(row);
      row.envelope_json = JSON.stringify(await seal(row));
      row.status = 'PENDING';
      const cols = Object.keys(row);
      db.run(`INSERT INTO local_tx_queue (${cols}) VALUES (${cols.map(() => '?')})`, Object.values(row));
      return row;
    },
    setStatus: (seq, status) => db.run('UPDATE local_tx_queue SET status=? WHERE local_seq_no=?', [status, seq]),
    // Deliberately leaves tx_hash and envelope_json untouched.
    tamperRow: (localSeqNo, newAmount) =>
      db.run('UPDATE local_tx_queue SET amount=? WHERE local_seq_no=?', [Number(newAmount).toFixed(2), localSeqNo]),
    async brokenRows() {
      const broken = new Set();
      let prev = GENESIS;
      for (const r of rows()) {
        if (r.prev_tx_hash !== prev || (await computeTxHash(r)) !== r.tx_hash) broken.add(r.local_seq_no);
        prev = r.tx_hash;
      }
      return broken;
    },
  };
}

export const toPayload = (r) => ({
  senderDeviceId: r.sender_device_id, receiverAccountId: r.receiver_account_id, amount: r.amount,
  idempotencyKey: r.idempotency_key, nonce: r.nonce, ttlExpiresAt: r.ttl_expires_at,
  localSeqNo: r.local_seq_no, prevTxHash: r.prev_tx_hash, txHash: r.tx_hash,
});
