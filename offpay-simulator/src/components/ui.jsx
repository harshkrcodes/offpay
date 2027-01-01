const tone = { SETTLED: 'bg-emerald-100 text-emerald-800', DUPLICATE: 'bg-slate-200 text-slate-700', QUARANTINED: 'bg-rose-100 text-rose-800' };
export const Badge = ({ s }) => <span className={`rounded px-1.5 py-0.5 text-xs font-medium ${tone[s] ?? 'bg-amber-100 text-amber-800'}`}>{s}</span>;
export const Online = ({ on, set }) => (
  <label className="flex items-center gap-1.5 text-sm">
    <input type="checkbox" checked={on} onChange={(e) => set(e.target.checked)} />{on ? 'Online' : 'Offline'}
  </label>
);
export const Panel = ({ title, right, children }) => (
  <section className="min-w-0 space-y-3 rounded-lg border border-slate-300 bg-white p-4">
    <header className="flex items-center justify-between"><h2 className="font-semibold">{title}</h2>{right}</header>
    {children}
  </section>
);
