// ADJUST request/response field names here to match your Spring DTOs.
async function http(path, body) {
  const res = await fetch('/api/v1' + path, body === undefined ? {} : {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`${res.status} ${path}: ${text.slice(0, 200)}`);
  return text ? JSON.parse(text) : {};
}

export const liveApi = {
  serverKey: () => http('/crypto/server-public-key'),
  register: (d) => http('/devices/register', d),
  lock: (a) => http('/allowances/lock', a),
  execute: (envelope) => http('/settlements/execute', { envelope, deliveryMode: 'DIRECT' }),
  relay: (envelope, relayPeerId) => http('/relay/packets', { envelope, relayPeerId }),
  syncBatch: (items) => http('/sync/batch', items),
  quarantine: async () => { const r = await http('/quarantine'); return r.content ?? r; },
  resolve: (id, resolution) => http(`/quarantine/${id}/resolve`, { resolution }),
};

export function statusOf(res) {
  const s = String(res?.status ?? res?.outcome ?? '').toUpperCase();
  return ['QUARANTINED', 'DUPLICATE', 'SETTLED'].find((k) => s.includes(k.slice(0, 6))) ?? 'UNKNOWN';
}
