import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import Avatar from '../../components/Avatar.jsx';
import Icon from '../../components/icons.jsx';
import { Button, Card, Empty, ErrorBanner, Input, Loading, StatusBadge } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { api, dateTime, moneyShort, timeAgo } from '../../services/api.js';
import { NewRequestDialog, ReportDialog } from '../../components/PayDialogs.jsx';

export default function People() {
  const navigate = useNavigate();
  const [contacts, setContacts] = useState(null);
  const [q, setQ] = useState('');
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => api('/pay/contacts').then(setContacts).catch(quiet ? () => {} : setError), []);
  useEffect(() => { load(); }, [load]);
  useLive(['transactions', 'requests'], load);

  const filtered = useMemo(() => {
    const s = q.trim().toLowerCase();
    return (contacts || []).filter((c) => !s || c.name.toLowerCase().includes(s) || (c.payId || '').includes(s));
  }, [contacts, q]);
  const people = filtered.filter((c) => !c.merchant);
  const shops = filtered.filter((c) => c.merchant);

  const row = (c) => (
    <li key={c.userId}>
      <button onClick={() => navigate(`/app/people/${c.userId}`)} className="-mx-2 flex w-full items-center gap-3 rounded-xl px-2 py-3 text-left hover:bg-slate-50">
        <Avatar name={c.name} id={c.userId} merchant={c.merchant} />
        <div className="min-w-0 flex-1">
          <p className="flex items-center gap-2 truncate font-medium text-slate-900">{c.name}{c.blocked && <span className="rounded bg-rose-50 px-1.5 text-[10px] font-semibold text-rose-700">BLOCKED</span>}</p>
          <p className="truncate text-xs text-slate-500">{c.lastDirection === 'SENT' ? 'You paid' : 'Received'} {moneyShort(c.lastAmount)} · {timeAgo(c.lastAt)}</p>
        </div>
        <Icon name="chevronRight" className="h-4 w-4 text-slate-400" />
      </button>
    </li>
  );

  return (
    <div className="mx-auto max-w-2xl space-y-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-slate-900">People</h1>
          <p className="mt-1 text-sm text-slate-500">Everyone you have paid or been paid by.</p>
        </div>
        <Link to="/app/pay" className="inline-flex items-center gap-2 rounded-lg bg-primary px-4 py-2 text-sm font-semibold text-primary-fg hover:bg-primary-hover"><Icon name="plus" className="h-4 w-4" /> New payment</Link>
      </div>
      <Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search by name or Pay ID" aria-label="Search contacts" />
      <ErrorBanner error={error} />
      {!contacts ? <Loading /> : filtered.length === 0 ? (
        <Card><Empty icon="users" title="No contacts yet" action={<Link to="/app/pay" className="text-sm font-medium text-brand-600">Pay someone</Link>} /></Card>
      ) : (
        <>
          {people.length > 0 && <Card title="People"><ul className="divide-y divide-slate-100">{people.map(row)}</ul></Card>}
          {shops.length > 0 && <Card title="Businesses"><ul className="divide-y divide-slate-100">{shops.map(row)}</ul></Card>}
        </>
      )}
    </div>
  );
}

/** Chat-style view of everything between you and one person. */
export function PersonThread() {
  const { id } = useParams();
  const navigate = useNavigate();
  const { toast, confirm } = useFeedback();
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [menu, setMenu] = useState(false);
  const [requesting, setRequesting] = useState(false);
  const [reporting, setReporting] = useState(false);
  const end = useRef(null);

  const load = useCallback((quiet) => api(`/pay/contacts/${id}`).then(setData).catch(quiet ? () => {} : setError), [id]);
  useEffect(() => { load(); }, [load]);
  useLive(['transactions', 'requests'], load);
  useEffect(() => { end.current?.scrollIntoView({ block: 'end' }); }, [data?.payments.length, data?.requests.length]);

  const items = useMemo(() => {
    if (!data) return [];
    const pays = data.payments.map((p) => ({ kind: 'pay', at: p.createdAt, p }));
    const reqs = data.requests.map((r) => ({ kind: 'req', at: r.createdAt, r }));
    return [...pays, ...reqs].sort((a, b) => new Date(a.at) - new Date(b.at));
  }, [data]);

  if (error) return <ErrorBanner error={error} />;
  if (!data) return <Loading rows={6} />;
  const c = data.contact;

  const toggleBlock = async () => {
    setMenu(false);
    if (c.blocked) {
      await api(`/pay/contacts/${c.userId}/block`, { method: 'DELETE' });
      toast(`${c.name} unblocked`);
    } else {
      if (!(await confirm({ title: `Block ${c.name}?`, message: 'They will not be able to send you money requests. You can unblock any time.', confirmLabel: 'Block', danger: true }))) return;
      await api(`/pay/contacts/${c.userId}/block`, { method: 'POST' });
      toast(`${c.name} blocked`, 'info');
    }
    load();
  };

  return (
    <div className="mx-auto flex max-w-2xl flex-col">
      {/* Header */}
      <div className="flex items-center gap-3 rounded-t-3xl border border-slate-200 bg-surface p-4">
        <button onClick={() => navigate('/app/people')} className="rounded-full p-1.5 text-slate-500 hover:bg-slate-100" aria-label="Back"><Icon name="chevronRight" className="h-5 w-5 rotate-180" /></button>
        <Avatar name={c.name} id={c.userId} merchant={c.merchant} danger={c.reportCount > 0} />
        <div className="min-w-0 flex-1">
          <p className="flex items-center gap-1.5 truncate font-semibold text-slate-900">{c.name}{c.verified && <Icon name="shieldCheck" className="h-4 w-4 text-emerald-600" />}</p>
          <p className="truncate text-xs text-slate-500">{c.payId} · <span className="font-mono">{c.maskedAccount}</span></p>
        </div>
        {!c.merchant && (
          <div className="relative">
            <button onClick={() => setMenu(!menu)} className="rounded-full p-2 text-slate-500 hover:bg-slate-100" aria-label="More options" aria-expanded={menu}><Icon name="menu" className="h-5 w-5" /></button>
            {menu && (
              <div role="menu" className="absolute right-0 z-20 mt-1 w-48 rounded-xl border border-slate-200 bg-surface p-1 shadow-xl animate-in">
                <button role="menuitem" onClick={toggleBlock} className="flex w-full items-center gap-2 rounded-lg px-3 py-2 text-sm text-slate-700 hover:bg-slate-50">
                  <Icon name="lock" className="h-4 w-4" /> {c.blocked ? 'Unblock' : 'Block'}
                </button>
                <button role="menuitem" onClick={() => { setMenu(false); setReporting(true); }} className="flex w-full items-center gap-2 rounded-lg px-3 py-2 text-sm text-rose-700 hover:bg-rose-50">
                  <Icon name="flag" className="h-4 w-4" /> Report scam
                </button>
              </div>
            )}
          </div>
        )}
      </div>
      {c.warningLevel === 'DANGER' && (
        <div className="border-x border-rose-200 bg-rose-50 px-4 py-2 text-xs font-medium text-rose-800" role="alert">
          <Icon name="alert" className="mr-1 inline h-4 w-4" /> {c.warnings.join(' ')}
        </div>
      )}

      {/* Conversation */}
      <div className="min-h-[50vh] space-y-3 border-x border-slate-200 bg-slate-50 p-4">
        {items.length === 0 && <p className="py-10 text-center text-sm text-slate-500">No payments yet. Say hello with your first payment.</p>}
        {items.map((it) => {
          if (it.kind === 'pay') {
            const p = it.p;
            const mine = p.direction === 'DEBIT';
            return (
              <div key={`p${p.id}`} className={`flex ${mine ? 'justify-end' : 'justify-start'}`}>
                <Link to={`/app/transactions/${p.id}`} className={`w-56 rounded-2xl p-3 shadow-sm transition hover:shadow-md ${mine ? 'rounded-br-md bg-primary text-primary-fg' : 'rounded-bl-md border border-slate-200 bg-surface text-slate-900'}`}>
                  <p className={`text-xs ${mine ? 'opacity-80' : 'text-slate-500'}`}>{mine ? 'You paid' : `${c.name.split(' ')[0]} paid you`}</p>
                  <p className="tabular text-2xl font-bold">{moneyShort(p.amount)}</p>
                  {p.description && <p className={`truncate text-xs ${mine ? 'opacity-80' : 'text-slate-500'}`}>{p.description}</p>}
                  <div className="mt-2 flex items-center justify-between gap-2">
                    <span className={`text-[11px] ${mine ? 'opacity-70' : 'text-slate-400'}`}>{dateTime(p.createdAt)}</span>
                    {p.status !== 'COMPLETED' && <StatusBadge status={p.status} />}
                    {p.status === 'COMPLETED' && <Icon name="check" className="h-4 w-4 opacity-80" />}
                  </div>
                </Link>
              </div>
            );
          }
          const r = it.r;
          const incoming = r.direction === 'INCOMING';
          return (
            <div key={`r${r.id}`} className="flex justify-center">
              <div className="w-64 rounded-2xl border border-dashed border-slate-300 bg-surface p-3 text-center">
                <p className="text-xs text-slate-500">{incoming ? `${c.name.split(' ')[0]} requested` : 'You requested'}</p>
                <p className="tabular text-xl font-bold text-slate-900">{moneyShort(r.amount)}</p>
                {r.note && <p className="text-xs text-slate-500">“{r.note}”</p>}
                <p className="mt-1 text-[11px] font-semibold uppercase tracking-wide text-slate-400">{r.status.toLowerCase()} · {timeAgo(r.createdAt)}</p>
                {incoming && r.status === 'PENDING' && <Link to="/app/requests" className="mt-2 inline-block text-xs font-semibold text-brand-600">Review request</Link>}
              </div>
            </div>
          );
        })}
        <div ref={end} />
      </div>

      {/* Actions */}
      <div className="sticky bottom-20 grid grid-cols-2 gap-2 rounded-b-3xl border border-slate-200 bg-surface p-3 md:bottom-0">
        <Button onClick={() => navigate(`/app/pay?to=${encodeURIComponent(c.payId)}`)} disabled={c.blocked} icon="send">Pay</Button>
        <Button variant="secondary" onClick={() => setRequesting(true)} disabled={c.merchant || c.blocked} icon="arrowDownLeft">Request</Button>
      </div>

      {requesting && (
        <NewRequestDialog presetFrom={c.payId} onClose={() => setRequesting(false)}
                          onCreated={(r) => { setRequesting(false); toast(`Requested ${moneyShort(r.amount)}`); load(); }} />
      )}
      {reporting && <ReportDialog person={c} onClose={() => setReporting(false)} onDone={() => { setReporting(false); load(); }} />}
    </div>
  );
}
