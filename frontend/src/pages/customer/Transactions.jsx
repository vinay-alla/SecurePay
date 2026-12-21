import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import Icon from '../../components/icons.jsx';
import OtpForm from '../../components/OtpForm.jsx';
import RiskPanel from '../../components/RiskPanel.jsx';
import { Amount, Button, Card, Empty, ErrorBanner, Input, KeyValue, Loading, PageHeader, Pager, RiskBadge, Select, StatusBadge } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, dateTime, money } from '../../services/api.js';
import { NewTicketDialog } from './Support.jsx';

const typeIcon = {
  TRANSFER: 'send', DEPOSIT: 'plus', WITHDRAWAL: 'arrowUpRight', BILL_PAYMENT: 'receipt', MERCHANT_PAYMENT: 'card', REVERSAL: 'undo',
};

const NO_FILTERS = { q: '', direction: '', type: '', status: '', from: '', to: '', min: '', max: '' };

/** The filters as a query string, leaving out the empty ones. Exported for tests. */
export function filterQuery(filters, page) {
  const p = new URLSearchParams({ page: String(page), size: '20' });
  Object.entries(filters).forEach(([k, v]) => { if (String(v).trim() !== '') p.set(k, String(v).trim()); });
  return p.toString();
}

export default function Transactions() {
  const t = useT();
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [filters, setFilters] = useState(NO_FILTERS);
  const [applied, setApplied] = useState(NO_FILTERS);
  const navigate = useNavigate();
  const query = filterQuery(applied, page);
  const busy = data && data.query !== query; // old results stay visible, dimmed, until the new ones arrive

  const load = useCallback((quiet) => api(`/transactions?${query}`)
    .then((d) => { setData({ ...d, query }); setError(null); })
    .catch(quiet ? () => {} : setError), [query]);
  useEffect(() => { load(); }, [load]);
  useLive(['transactions'], load);

  // Typing in the search box filters after a short pause instead of on every key.
  useEffect(() => {
    const id = setTimeout(() => { if (filters.q !== applied.q) { setPage(0); setApplied((a) => ({ ...a, q: filters.q })); } }, 350);
    return () => clearTimeout(id);
  }, [filters.q, applied.q]);

  const set = (k) => (e) => {
    const next = { ...filters, [k]: e.target.value };
    setFilters(next);
    if (k !== 'q') { setPage(0); setApplied(next); }
  };
  const active = Object.entries(applied).some(([, v]) => v !== '');
  const clear = () => { setFilters(NO_FILTERS); setApplied(NO_FILTERS); setPage(0); };

  return (
    <>
      <PageHeader icon="list" title={t('nav.transactions')} subtitle="Everything in and out of your accounts, newest first." />
      <ErrorBanner error={error} />
      <Card className="mb-4">
        <form role="search" onSubmit={(e) => e.preventDefault()} className="grid grid-cols-2 gap-3 md:grid-cols-4 lg:grid-cols-9">
          <div className="col-span-2 lg:col-span-2">
            <label className="sr-only" htmlFor="tx-search">Search</label>
            <Input id="tx-search" type="search" placeholder="Search name, reference, note" value={filters.q} onChange={set('q')} maxLength={100} />
          </div>
          <Select aria-label="Direction" value={filters.direction} onChange={set('direction')}>
            <option value="">In and out</option><option value="CREDIT">Money in</option><option value="DEBIT">Money out</option>
          </Select>
          <Select aria-label="Type" value={filters.type} onChange={set('type')}>
            <option value="">All types</option>
            {['TRANSFER', 'DEPOSIT', 'WITHDRAWAL', 'BILL_PAYMENT', 'MERCHANT_PAYMENT', 'REVERSAL'].map((x) => <option key={x} value={x}>{x.replaceAll('_', ' ').toLowerCase()}</option>)}
          </Select>
          <Select aria-label="Status" value={filters.status} onChange={set('status')}>
            <option value="">Any status</option>
            {['COMPLETED', 'PENDING_VERIFICATION', 'HELD', 'DECLINED', 'FAILED', 'REVERSED'].map((x) => <option key={x} value={x}>{x.replaceAll('_', ' ').toLowerCase()}</option>)}
          </Select>
          <Input aria-label="From date" type="date" value={filters.from} max={filters.to || undefined} onChange={set('from')} />
          <Input aria-label="To date" type="date" value={filters.to} min={filters.from || undefined} onChange={set('to')} />
          <div className="col-span-2 flex gap-2">
            <Input aria-label="Minimum amount" type="number" min="0" step="0.01" placeholder="Min ₹" value={filters.min} onChange={set('min')} />
            <Input aria-label="Maximum amount" type="number" min="0" step="0.01" placeholder="Max ₹" value={filters.max} onChange={set('max')} />
          </div>
        </form>
        {active && (
          <div className="mt-3 flex items-center justify-between text-xs text-slate-500">
            <span aria-live="polite">{data ? `${data.total} matching transaction${data.total === 1 ? '' : 's'}` : 'Searching...'}</span>
            <button type="button" onClick={clear} className="font-medium text-brand-700 hover:underline">Clear filters</button>
          </div>
        )}
      </Card>
      <Card padded={false} className={busy && data ? 'opacity-60 transition-opacity' : ''}>
        {!data ? <div className="p-5"><Loading /></div> : data.items.length === 0 ? (
          active ? <Empty icon="list" title="Nothing matches these filters" action={<Button variant="secondary" onClick={clear}>Clear filters</Button>} />
            : <Empty icon="list" title="No transactions yet" />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[680px] text-sm">
              <thead className="border-b border-slate-100 text-left text-xs uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-5 py-3 font-medium">Description</th>
                  <th className="px-2 py-3 font-medium">Date</th>
                  <th className="px-2 py-3 font-medium">Status</th>
                  <th className="px-2 py-3 font-medium">Risk</th>
                  <th className="px-5 py-3 text-right font-medium">Amount</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.items.map((x) => (
                  <tr key={x.id} tabIndex={0} className="cursor-pointer hover:bg-slate-50 focus:bg-slate-50"
                      onClick={() => navigate(`/app/transactions/${x.id}`)}
                      onKeyDown={(e) => e.key === 'Enter' && navigate(`/app/transactions/${x.id}`)}>
                    <td className="px-5 py-3">
                      <div className="flex items-center gap-3">
                        <span className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-full ${x.direction === 'CREDIT' ? 'bg-emerald-50 text-emerald-700' : 'bg-slate-100 text-slate-600'}`}>
                          <Icon name={typeIcon[x.type] || 'send'} className="h-4 w-4" />
                        </span>
                        <div className="min-w-0">
                          <p className="truncate font-medium text-slate-900">{x.description}</p>
                          <p className="text-xs text-slate-500">{x.direction === 'DEBIT' ? `to ${x.toName}` : `from ${x.fromName}`} · {x.category.toLowerCase()}{x.scheduled && ' · scheduled'}</p>
                        </div>
                      </div>
                    </td>
                    <td className="whitespace-nowrap px-2 py-3 text-slate-500">{dateTime(x.createdAt)}</td>
                    <td className="px-2 py-3"><StatusBadge status={x.status} /></td>
                    <td className="px-2 py-3">{x.direction === 'DEBIT' ? <RiskBadge level={x.riskLevel} score={x.riskScore} /> : <span className="text-xs text-slate-400">-</span>}</td>
                    <td className="px-5 py-3 text-right"><Amount value={x.amount} direction={x.direction} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <div className="px-5 pb-4"><Pager page={page} totalPages={data?.totalPages} onChange={setPage} /></div>
      </Card>
    </>
  );
}

export function TransactionDetail() {
  const { id } = useParams();
  const { toast } = useFeedback();
  const navigate = useNavigate();
  const [detail, setDetail] = useState(null);
  const [error, setError] = useState(null);
  const [reporting, setReporting] = useState(false);

  const load = useCallback((quiet) => api(`/transactions/${id}`).then(setDetail).catch(quiet ? () => {} : setError), [id]);
  useEffect(() => { load(); }, [load]);
  useLive(['transactions'], load);

  if (error) return <ErrorBanner error={error} />;
  if (!detail) return <Loading rows={6} />;
  const x = detail.transaction;

  return (
    <>
      <PageHeader title={<span className="tabular">{money(x.amount)}</span>} subtitle={x.description}
                  action={<div className="flex gap-2">
                    <Button variant="secondary" icon="flag" onClick={() => setReporting(true)}>Report a problem</Button>
                    <Link to="/app/transactions" className="inline-flex items-center rounded-lg px-3 py-2 text-sm text-brand-700 hover:bg-brand-50">Back</Link>
                  </div>} />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card title="Details" action={<StatusBadge status={x.status} />}>
          <KeyValue rows={[
            ['Reference', <span key="r" className="tabular">{x.reference}</span>],
            ['Type', x.type.replaceAll('_', ' ').toLowerCase()],
            ['Category', x.category.toLowerCase()],
            ['From', `${x.fromName} · ${x.fromAccountNumber}`],
            ['To', `${x.toName} · ${x.toAccountNumber}`],
            x.merchantReference && ['Consumer number', x.merchantReference],
            x.cardId && ['Paid with', 'Virtual card'],
            x.scheduled && ['Origin', 'Scheduled payment'],
            ['Created', dateTime(x.createdAt)],
            ['Completed', dateTime(x.completedAt)],
            x.failureReason && ['Reason', x.failureReason],
            x.reviewedBy && ['Reviewed by', 'SecurePay fraud team'],
          ]} />
          {x.status === 'REVERSED' && <p className="mt-3 rounded-lg bg-violet-50 p-3 text-sm text-violet-700">This payment was reversed and the money returned.</p>}
          {x.status === 'PENDING_VERIFICATION' && x.direction === 'DEBIT' && (
            <div className="mt-4"><OtpForm transactionId={x.id} onResult={() => load()} /></div>
          )}
        </Card>
        <div className="space-y-4">
          {detail.risk && <Card title="Risk assessment"><RiskPanel risk={detail.risk} /></Card>}
          <Card title="Ledger entries" subtitle="Double-entry: every debit has a matching credit.">
            {detail.ledger.length === 0 ? <Empty icon="scroll">No money has moved for this transaction.</Empty> : (
              <ul className="divide-y divide-slate-100 text-sm">
                {detail.ledger.map((e, i) => (
                  <li key={i} className="flex justify-between py-2">
                    <span className="tabular text-slate-600">{e.direction} {e.accountNumber}</span>
                    <span className="tabular text-slate-900">{money(e.amount)} <span className="text-xs text-slate-400">bal {money(e.balanceAfter)}</span></span>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>
      </div>
      {reporting && (
        <NewTicketDialog presetTransaction={x} presetCategory={x.direction === 'DEBIT' ? 'UNAUTHORIZED_TRANSACTION' : 'DISPUTE'}
                         onClose={() => setReporting(false)}
                         onCreated={(res) => { setReporting(false); toast(`Reported. Ticket ${res.ticket.ticketNumber}${res.ticket.caseNumber ? `, case ${res.ticket.caseNumber}` : ''}.`); navigate('/app/support?tab=tickets'); }} />
      )}
    </>
  );
}
