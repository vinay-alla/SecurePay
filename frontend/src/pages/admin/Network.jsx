import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import Icon from '../../components/icons.jsx';
import { Button, Card, Empty, ErrorBanner, Field, Input, Loading, PageHeader, Select } from '../../components/ui.jsx';
import { api, money } from '../../services/api.js';

const W = 720;
const H = 660;
// Ring radii per hop; the outer ring plus its labels must still fit inside the viewBox.
const RINGS = [0, 125, 210, 275];

/** Radial layout: the investigated account in the centre, each BFS level on its own ring. */
function layout(nodes) {
  const byDepth = {};
  nodes.forEach((n) => { (byDepth[n.depth] ||= []).push(n); });
  const pos = {};
  Object.entries(byDepth).forEach(([depth, list]) => {
    const r = RINGS[Number(depth)] ?? RINGS[RINGS.length - 1];
    list.forEach((n, i) => {
      const angle = (2 * Math.PI * i) / list.length - Math.PI / 2 + Number(depth) * 0.35;
      pos[n.accountNumber] = { x: W / 2 + r * Math.cos(angle), y: H / 2 + r * Math.sin(angle) };
    });
  });
  return pos;
}

function nodeColor(n, root) {
  if (n.accountNumber === root) return '#22d3ee';
  if (n.flagged) return '#e11d48';
  if (n.merchant) return '#a78bfa';
  return '#64748b';
}

export default function Network() {
  const [params, setParams] = useSearchParams();
  const [form, setForm] = useState({ account: params.get('account') || '', depth: '2', days: '30' });
  const [graph, setGraph] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [hover, setHover] = useState(null);

  const explore = async (account = form.account) => {
    if (!account.trim()) return;
    setBusy(true);
    setError(null);
    try {
      setGraph(await api(`/admin/network?${new URLSearchParams({ accountNumber: account.trim(), depth: form.depth, days: form.days })}`));
      setParams({ account: account.trim() });
    } catch (err) {
      setError(err);
      setGraph(null);
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (form.account) explore(form.account); // eslint-disable-line react-hooks/set-state-in-effect
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const pos = useMemo(() => (graph ? layout(graph.nodes) : {}), [graph]);
  const maxTotal = Math.max(1, ...(graph?.edges || []).map((e) => Number(e.total)));

  return (
    <>
      <PageHeader icon="network" title="Fraud network" subtitle="Follow the money: breadth-first search over transfers around an account." />
      <Card className="mb-4">
        <form onSubmit={(e) => { e.preventDefault(); explore(); }} className="flex flex-wrap items-end gap-3">
          <div className="w-56"><Field label="Account number"><Input value={form.account} onChange={(e) => setForm({ ...form, account: e.target.value })} placeholder="SP0123456789" required /></Field></div>
          <div className="w-32"><Field label="Hops"><Select value={form.depth} onChange={(e) => setForm({ ...form, depth: e.target.value })}><option value="1">1</option><option value="2">2</option><option value="3">3</option></Select></Field></div>
          <div className="w-36"><Field label="Window"><Select value={form.days} onChange={(e) => setForm({ ...form, days: e.target.value })}><option value="7">7 days</option><option value="30">30 days</option><option value="90">90 days</option><option value="180">180 days</option></Select></Field></div>
          <Button type="submit" icon="network" busy={busy}>Explore</Button>
        </form>
      </Card>
      <ErrorBanner error={error} />
      {busy && !graph ? <Loading rows={6} /> : !graph ? (
        <Card><Empty icon="network" title="Enter an account to start">Tip: open it from Customers, or run a round-tripping scenario in the Simulation lab first.</Empty></Card>
      ) : (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
          <Card className="lg:col-span-2" padded={false}>
            <div className="flex flex-wrap gap-4 px-5 pt-4 text-xs text-slate-600">
              {[['#22d3ee', 'Investigated'], ['#64748b', 'Customer'], ['#a78bfa', 'Merchant'], ['#e11d48', 'High-risk / frozen']].map(([c, l]) => (
                <span key={l} className="flex items-center gap-1.5"><span className="h-3 w-3 rounded-full" style={{ background: c }} />{l}</span>
              ))}
            </div>
            <svg viewBox={`0 0 ${W} ${H}`} className="h-auto w-full" role="img" aria-label={`Money flows around ${graph.root}`}>
              <defs>
                <marker id="arrow" viewBox="0 0 10 10" refX="22" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                  <path d="M0 0 10 5 0 10z" fill="#94a3b8" />
                </marker>
                <marker id="arrow-red" viewBox="0 0 10 10" refX="22" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                  <path d="M0 0 10 5 0 10z" fill="#e11d48" />
                </marker>
              </defs>
              {RINGS.slice(1, Number(graph.depth) + 1).map((r) => (
                <circle key={r} cx={W / 2} cy={H / 2} r={r} fill="none" stroke="currentColor" className="text-slate-100" strokeDasharray="4 6" />
              ))}
              {graph.edges.map((e) => {
                const a = pos[e.from];
                const b = pos[e.to];
                if (!a || !b) return null;
                const reverse = graph.edges.some((x) => x.from === e.to && x.to === e.from);
                const mx = (a.x + b.x) / 2 + (reverse ? (b.y - a.y) * 0.15 : 0);
                const my = (a.y + b.y) / 2 - (reverse ? (b.x - a.x) * 0.15 : 0);
                return (
                  <path key={`${e.from}>${e.to}`} d={`M${a.x},${a.y} Q${mx},${my} ${b.x},${b.y}`} fill="none"
                        stroke={e.flagged ? '#e11d48' : '#94a3b8'} strokeOpacity={hover && hover !== e.from && hover !== e.to ? 0.15 : 0.8}
                        strokeWidth={1 + (Number(e.total) / maxTotal) * 4} markerEnd={`url(#${e.flagged ? 'arrow-red' : 'arrow'})`}>
                    <title>{`${e.from} → ${e.to}: ${money(e.total)} in ${e.count} payment(s)`}</title>
                  </path>
                );
              })}
              {graph.nodes.map((n) => {
                const p = pos[n.accountNumber];
                const root = n.accountNumber === graph.root;
                return (
                  <g key={n.accountNumber} transform={`translate(${p.x},${p.y})`} className="cursor-pointer"
                     onMouseEnter={() => setHover(n.accountNumber)} onMouseLeave={() => setHover(null)}
                     onClick={() => { setForm({ ...form, account: n.accountNumber }); explore(n.accountNumber); }}>
                    <circle r={root ? 18 : 13} fill={nodeColor(n, graph.root)} stroke="var(--color-surface)" strokeWidth="3" />
                    {n.status === 'FROZEN' && <text y="4" textAnchor="middle" fontSize="11" fill="#fff">❄</text>}
                    <text y={root ? 34 : 28} textAnchor="middle" fontSize="11" className="fill-slate-700 font-medium">{n.owner.length > 18 ? `${n.owner.slice(0, 17)}…` : n.owner}</text>
                    <text y={root ? 47 : 41} textAnchor="middle" fontSize="9" className="fill-slate-400">{n.accountNumber}</text>
                    <title>{`${n.owner} · ${n.accountNumber} · ${n.status}. Click to explore from here.`}</title>
                  </g>
                );
              })}
            </svg>
          </Card>
          <div className="space-y-4">
            <Card title="Findings">
              {graph.findings.length === 0 ? <p className="text-sm text-slate-500">No suspicious patterns in this window.</p> : (
                <ul className="space-y-2">
                  {graph.findings.map((f) => (
                    <li key={f} className="flex gap-2 text-sm text-slate-800"><Icon name="alert" className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" />{f}</li>
                  ))}
                </ul>
              )}
            </Card>
            <Card title="Flows">
              <ul className="max-h-80 space-y-1 overflow-y-auto text-xs">
                {[...graph.edges].sort((a, b) => Number(b.total) - Number(a.total)).map((e) => (
                  <li key={`${e.from}>${e.to}`} className={`flex justify-between gap-2 rounded px-2 py-1 ${e.flagged ? 'bg-rose-50 text-rose-800' : 'text-slate-600'}`}>
                    <span className="tabular truncate">{e.from} → {e.to}</span>
                    <span className="tabular shrink-0">{money(e.total)} ×{e.count}</span>
                  </li>
                ))}
              </ul>
              <p className="mt-2 text-xs text-slate-500">{graph.nodes.length} accounts · {graph.edges.length} flows · {graph.depth} hop(s) · {graph.days} days</p>
            </Card>
          </div>
        </div>
      )}
    </>
  );
}
