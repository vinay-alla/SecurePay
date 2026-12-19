import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import Icon from '../../components/icons.jsx';
import RiskPanel from '../../components/RiskPanel.jsx';
import { Amount, Button, Card, Empty, ErrorBanner, Field, KeyValue, Loading, Modal, PageHeader, Pager, Select, StatCard, StatusBadge, Tabs, Textarea, Toggle } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { api, dateTime, money } from '../../services/api.js';

const priorityTone = {
  CRITICAL: 'bg-rose-600 text-white', HIGH: 'bg-orange-500 text-white', MEDIUM: 'bg-amber-400 text-slate-900', LOW: 'bg-slate-200 text-slate-700',
};

function Priority({ value }) {
  return <span className={`rounded px-1.5 py-0.5 text-[11px] font-bold ${priorityTone[value]}`}>{value}</span>;
}

export default function Cases() {
  const navigate = useNavigate();
  const [status, setStatus] = useState('OPEN');
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [stats, setStats] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => Promise.all([
    api(`/admin/cases?status=${status}&page=${page}&size=25`).then(setData).catch(quiet ? () => {} : setError),
    api('/admin/cases/stats').then(setStats).catch(() => {}),
  ]), [status, page]);
  useEffect(() => { load(); }, [load]);
  useLive(['cases'], load);

  return (
    <>
      <PageHeader icon="flag" title="Fraud cases" subtitle="Highest priority first, then oldest. Opened automatically for held/declined payments and customer disputes."
                  action={<Tabs value={status} onChange={(v) => { setStatus(v); setPage(0); }}
                                tabs={[{ value: 'OPEN', label: 'Open' }, { value: 'RESOLVED', label: 'Resolved' }, { value: 'ALL', label: 'All' }]} />} />
      {stats && (
        <div className="mb-4 grid grid-cols-2 gap-3 md:grid-cols-4">
          <StatCard label="Open" value={stats.open} icon="flag" tone="rose" />
          <StatCard label="Confirmed fraud" value={stats.confirmedFraud} icon="alert" tone="orange" />
          <StatCard label="False positives" value={stats.falsePositives} icon="check" tone="emerald" />
          <StatCard label="Hold precision" value={stats.holdPrecision == null ? '–' : `${Math.round(stats.holdPrecision * 100)}%`} icon="target"
                    hint="Confirmed ÷ (confirmed + false positives)" />
        </div>
      )}
      <ErrorBanner error={error} />
      <Card padded={false}>
        {!data ? <div className="p-5"><Loading /></div> : data.items.length === 0 ? <Empty icon="shieldCheck" title="Queue is clear">No cases match this filter.</Empty> : (
          <ul className="divide-y divide-slate-100">
            {data.items.map((c) => (
              <li key={c.id}>
                <button onClick={() => navigate(`/admin/cases/${c.id}`)} className="flex w-full flex-wrap items-center gap-3 px-5 py-3 text-left hover:bg-slate-50">
                  <Priority value={c.priority} />
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-medium text-slate-900">{c.summary}</p>
                    <p className="text-xs text-slate-500">
                      <span className="tabular">{c.caseNumber}</span> · {c.customerName} · {c.source.replaceAll('_', ' ').toLowerCase()} · {dateTime(c.createdAt)}
                      {c.assignedTo && ` · ${c.assignedTo}`}
                    </p>
                  </div>
                  {c.riskScore != null && <span className="tabular text-sm text-slate-500">score {c.riskScore}</span>}
                  <StatusBadge status={c.resolution || c.status} />
                  <Icon name="chevronRight" className="h-4 w-4 text-slate-400" />
                </button>
              </li>
            ))}
          </ul>
        )}
        <div className="px-5 pb-4"><Pager page={page} totalPages={data?.totalPages} onChange={setPage} /></div>
      </Card>
    </>
  );
}

export function CaseDetail() {
  const { id } = useParams();
  const { toast, confirm, prompt } = useFeedback();
  const [detail, setDetail] = useState(null);
  const [analysts, setAnalysts] = useState([]);
  const [note, setNote] = useState('');
  const [resolving, setResolving] = useState(false);
  const [resolution, setResolution] = useState({ resolution: 'CONFIRMED_FRAUD', note: '', freezeAccounts: false });
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => api(`/admin/cases/${id}`).then(setDetail).catch(quiet ? () => {} : setError), [id]);
  useLive(['cases', 'transactions'], load);
  useEffect(() => {
    load();
    api('/admin/analysts').then(setAnalysts).catch(() => {});
  }, [load]);

  const act = async (fn, message) => {
    try {
      await fn();
      toast(message);
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  if (error) return <ErrorBanner error={error} />;
  if (!detail) return <Loading rows={8} />;
  const c = detail.fraudCase;
  const txn = detail.transaction?.transaction;
  const open = c.status === 'OPEN' || c.status === 'INVESTIGATING';

  const review = async (approve) => {
    const ok = await confirm({ title: approve ? 'Approve and release this payment?' : 'Reject this payment?', danger: !approve,
      message: approve ? 'The money is sent and the case is resolved as a false positive.' : 'The money is returned to the customer and the case is resolved as confirmed fraud.',
      confirmLabel: approve ? 'Approve' : 'Reject' });
    if (ok) act(() => api(`/admin/transactions/${txn.id}/review`, { method: 'POST', body: { approve, note: note || null } }), approve ? 'Approved' : 'Rejected');
  };

  const reverse = async () => {
    const reason = await prompt({ title: 'Reverse this payment?', message: 'Creates a REVERSAL that returns the money to the payer, if the recipient still has it.',
      placeholder: 'Reason (recorded in the audit log)', confirmLabel: 'Reverse', danger: true });
    if (reason) act(() => api(`/admin/transactions/${txn.id}/reverse`, { method: 'POST', body: { reason } }), 'Payment reversed');
  };

  return (
    <>
      <PageHeader title={<span className="flex items-center gap-3"><span className="tabular">{c.caseNumber}</span><Priority value={c.priority} /></span>}
                  subtitle={c.summary}
                  action={<div className="flex items-center gap-2"><StatusBadge status={c.status} /><Link to="/admin/cases" className="text-sm text-brand-700">All cases</Link></div>} />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <div className="space-y-4 lg:col-span-2">
          {txn && (
            <Card title="Flagged transaction" action={<StatusBadge status={txn.status} />}>
              <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                <div>
                  <p className="tabular text-2xl font-semibold text-slate-900">{money(txn.amount)}</p>
                  <KeyValue rows={[
                    ['Reference', txn.reference], ['Type', txn.type.replaceAll('_', ' ').toLowerCase()],
                    ['From', `${txn.fromName} · ${txn.fromAccountNumber}`], ['To', `${txn.toName} · ${txn.toAccountNumber}`],
                    ['When', dateTime(txn.createdAt)], txn.failureReason && ['Reason', txn.failureReason],
                  ]} />
                  <div className="mt-3 flex flex-wrap gap-2">
                    {txn.status === 'HELD' && <>
                      <Button icon="check" onClick={() => review(true)}>Approve</Button>
                      <Button variant="danger" icon="x" onClick={() => review(false)}>Reject</Button>
                    </>}
                    {txn.status === 'COMPLETED' && ['TRANSFER', 'BILL_PAYMENT', 'MERCHANT_PAYMENT'].includes(txn.type) && (
                      <Button variant="secondary" icon="undo" onClick={reverse}>Reverse payment</Button>
                    )}
                  </div>
                </div>
                {detail.transaction.risk ? <RiskPanel risk={detail.transaction.risk} /> : <p className="text-sm text-slate-500">No risk assessment (deposit or failed check).</p>}
              </div>
            </Card>
          )}
          <Card title="Investigation notes">
            <ol className="relative space-y-4 border-l border-slate-200 pl-5">
              {detail.notes.map((n) => (
                <li key={n.id}>
                  <span className="absolute -left-1.5 mt-1.5 h-3 w-3 rounded-full border-2 border-surface bg-brand-600" />
                  <p className="text-xs text-slate-500">{n.author} · {dateTime(n.createdAt)}</p>
                  <p className="mt-0.5 whitespace-pre-wrap text-sm text-slate-800">{n.note}</p>
                </li>
              ))}
            </ol>
            {open && (
              <form className="mt-4 space-y-2" onSubmit={(e) => { e.preventDefault(); act(() => api(`/admin/cases/${id}/notes`, { method: 'POST', body: { note } }), 'Note added'); setNote(''); }}>
                <Textarea value={note} onChange={(e) => setNote(e.target.value)} maxLength={2000} placeholder="Add a finding, a call summary, evidence…" aria-label="New note" />
                <Button type="submit" variant="secondary" disabled={!note.trim()}>Add note</Button>
              </form>
            )}
          </Card>
          <Card title="Customer's recent activity" padded={false}>
            <ul className="divide-y divide-slate-100">
              {detail.recentActivity.map((x) => (
                <li key={x.id} className="flex items-center justify-between gap-3 px-5 py-2 text-sm">
                  <span className="min-w-0 truncate text-slate-700">{x.description}</span>
                  <span className="flex shrink-0 items-center gap-2"><StatusBadge status={x.status} /><Amount value={x.amount} direction={x.direction} /></span>
                </li>
              ))}
            </ul>
          </Card>
        </div>

        <div className="space-y-4">
          <Card title="Case">
            <KeyValue rows={[
              ['Customer', c.customerName], ['Email', c.customerEmail], ['Source', c.source.replaceAll('_', ' ').toLowerCase()],
              ['Risk score', c.riskScore ?? '-'], ['Opened', dateTime(c.createdAt)], ['Assigned', c.assignedTo || 'Unassigned'],
              c.resolution && ['Resolution', c.resolution.replaceAll('_', ' ').toLowerCase()], c.resolvedAt && ['Resolved', dateTime(c.resolvedAt)],
            ]} />
            {c.resolutionNote && <p className="mt-2 rounded-lg bg-slate-50 p-2 text-sm text-slate-700">{c.resolutionNote}</p>}
          </Card>
          {open && (
            <Card title="Actions">
              <div className="space-y-3">
                <Field label="Assign to">
                  <Select value={c.assignedTo || ''} onChange={(e) => e.target.value && act(() => api(`/admin/cases/${id}/assign`, { method: 'POST', body: { analystEmail: e.target.value } }), 'Case assigned')}>
                    <option value="">Choose an analyst</option>
                    {analysts.map((a) => <option key={a.email} value={a.email}>{a.fullName}</option>)}
                  </Select>
                </Field>
                <Button className="w-full" variant="secondary" icon="check" onClick={() => setResolving(true)} disabled={txn?.status === 'HELD'}>Resolve case</Button>
                {txn?.status === 'HELD' && <p className="text-xs text-slate-500">Approve or reject the held payment to resolve this case.</p>}
              </div>
            </Card>
          )}
          {c.status === 'RESOLVED' && (
            <Button className="w-full" variant="secondary" onClick={() => act(() => api(`/admin/cases/${id}/close`, { method: 'POST' }), 'Case closed')}>Close case</Button>
          )}
          {detail.otherCasesForCustomer.length > 0 && (
            <Card title="Other cases for this customer">
              <ul className="space-y-2 text-sm">
                {detail.otherCasesForCustomer.map((o) => (
                  <li key={o.id}><Link className="flex justify-between gap-2 text-brand-700" to={`/admin/cases/${o.id}`}><span className="tabular">{o.caseNumber}</span><StatusBadge status={o.resolution || o.status} /></Link></li>
                ))}
              </ul>
            </Card>
          )}
        </div>
      </div>

      {resolving && (
        <Modal title={`Resolve ${c.caseNumber}`} onClose={() => setResolving(false)}>
          <form className="space-y-4" onSubmit={(e) => {
            e.preventDefault();
            act(() => api(`/admin/cases/${id}/resolve`, { method: 'POST', body: resolution }), 'Case resolved');
            setResolving(false);
          }}>
            <Field label="Outcome">
              <Select value={resolution.resolution} onChange={(e) => setResolution({ ...resolution, resolution: e.target.value })}>
                <option value="CONFIRMED_FRAUD">Confirmed fraud</option>
                <option value="FALSE_POSITIVE">False positive</option>
                <option value="CUSTOMER_ERROR">Customer error</option>
                <option value="NO_ACTION">No action needed</option>
              </Select>
            </Field>
            <Field label="Resolution note (sent to the customer for disputes)">
              <Textarea required maxLength={1000} value={resolution.note} onChange={(e) => setResolution({ ...resolution, note: e.target.value })} />
            </Field>
            {resolution.resolution === 'CONFIRMED_FRAUD' && (
              <Toggle label="Freeze the customer's accounts" description="Stops all outgoing payments until support unfreezes them."
                      checked={resolution.freezeAccounts} onChange={(v) => setResolution({ ...resolution, freezeAccounts: v })} />
            )}
            <Button type="submit" className="w-full" disabled={!resolution.note.trim()}>Resolve</Button>
          </form>
        </Modal>
      )}
    </>
  );
}
