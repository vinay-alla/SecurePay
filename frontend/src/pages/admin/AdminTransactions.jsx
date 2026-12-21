import { useCallback, useEffect, useState } from 'react';
import RiskPanel from '../../components/RiskPanel.jsx';
import { Button, Card, Empty, ErrorBanner, Input, KeyValue, Loading, Modal, PageHeader, Pager, RiskBadge, Select, StatusBadge } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { api, dateTime, money } from '../../services/api.js';

const STATUSES = ['COMPLETED', 'PENDING_VERIFICATION', 'HELD', 'DECLINED', 'FAILED', 'REVERSED'];
const LEVELS = ['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'];
const REVERSIBLE = ['TRANSFER', 'BILL_PAYMENT', 'MERCHANT_PAYMENT'];

export default function AdminTransactions() {
  const { toast, prompt } = useFeedback();
  const [filter, setFilter] = useState({ status: '', riskLevel: '', q: '' });
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [selected, setSelected] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => {
    const q = new URLSearchParams({ page, size: 25 });
    // Status, risk and text combine: e.g. HELD + CRITICAL + a customer's name.
    if (filter.status) q.set('status', filter.status);
    if (filter.riskLevel) q.set('riskLevel', filter.riskLevel);
    if (filter.q) q.set('q', filter.q);
    return api(`/admin/transactions?${q}`).then(setData).catch(quiet ? () => {} : setError);
  }, [filter, page]);
  useEffect(() => { load(); }, [load]);
  useLive(['transactions'], load);
  useEffect(() => {
    const id = setTimeout(() => { if (search.trim() !== filter.q) { setPage(0); setFilter((f) => ({ ...f, q: search.trim() })); } }, 350);
    return () => clearTimeout(id);
  }, [search, filter.q]);

  const open = (t) => api(`/admin/transactions/${t.id}`).then(setSelected).catch(setError);

  const reverse = async () => {
    const t = selected.transaction;
    const reason = await prompt({ title: `Reverse ${t.reference}?`, message: `Returns ${money(t.amount)} to ${t.fromName}, if the recipient still has it.`,
      placeholder: 'Reason (recorded in the audit log)', confirmLabel: 'Reverse', danger: true });
    if (!reason) return;
    try {
      const res = await api(`/admin/transactions/${t.id}/reverse`, { method: 'POST', body: { reason } });
      toast(res.message);
      setSelected(null);
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  return (
    <>
      <PageHeader icon="activity" title="Transaction monitoring"
                  action={
                    <div className="flex flex-wrap gap-2">
                      <div className="w-56">
                        <Input type="search" aria-label="Search transactions" placeholder="Name, account, reference"
                               value={search} maxLength={100} onChange={(e) => setSearch(e.target.value)} />
                      </div>
                      <Select aria-label="Status filter" value={filter.status} onChange={(e) => { setPage(0); setFilter({ ...filter, status: e.target.value }); }}>
                        <option value="">Any status</option>
                        {STATUSES.map((s) => <option key={s} value={s}>{s.replaceAll('_', ' ')}</option>)}
                      </Select>
                      <Select aria-label="Risk filter" value={filter.riskLevel} onChange={(e) => { setPage(0); setFilter({ ...filter, riskLevel: e.target.value }); }}>
                        <option value="">Any risk</option>
                        {LEVELS.map((s) => <option key={s} value={s}>{s}</option>)}
                      </Select>
                    </div>
                  } />
      <ErrorBanner error={error} />
      <Card padded={false}>
        {!data ? <div className="p-5"><Loading /></div> : data.items.length === 0 ? <Empty icon="activity" title="No transactions match" /> : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[780px] text-sm">
              <thead className="border-b border-slate-100 text-left text-xs uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-5 py-3">Date</th><th className="px-2 py-3">Reference</th><th className="px-2 py-3">From → To</th>
                  <th className="px-2 py-3">Status</th><th className="px-2 py-3">Risk</th><th className="px-5 py-3 text-right">Amount</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.items.map((t) => (
                  <tr key={t.id} tabIndex={0} className="cursor-pointer hover:bg-slate-50" onClick={() => open(t)} onKeyDown={(e) => e.key === 'Enter' && open(t)}>
                    <td className="whitespace-nowrap px-5 py-2.5 text-slate-500">{dateTime(t.createdAt)}</td>
                    <td className="tabular px-2 py-2.5 text-xs text-slate-700">{t.reference}</td>
                    <td className="px-2 py-2.5 text-xs text-slate-700">{t.fromName} → {t.toName}<br /><span className="text-slate-400">{t.type.replaceAll('_', ' ').toLowerCase()}</span></td>
                    <td className="px-2 py-2.5"><StatusBadge status={t.status} /></td>
                    <td className="px-2 py-2.5"><RiskBadge level={t.riskLevel} score={t.riskScore} /></td>
                    <td className="tabular px-5 py-2.5 text-right font-medium text-slate-900">{money(t.amount)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <div className="px-5 pb-4"><Pager page={page} totalPages={data?.totalPages} onChange={setPage} /></div>
      </Card>
      {selected && (
        <Modal title={selected.transaction.reference} onClose={() => setSelected(null)} wide>
          <div className="flex items-center gap-3">
            <p className="tabular text-2xl font-semibold text-slate-900">{money(selected.transaction.amount)}</p>
            <StatusBadge status={selected.transaction.status} />
          </div>
          <KeyValue rows={[
            ['From', `${selected.transaction.fromName} · ${selected.transaction.fromAccountNumber}`],
            ['To', `${selected.transaction.toName} · ${selected.transaction.toAccountNumber}`],
            ['Initiated by', selected.transaction.initiatedBy], ['When', dateTime(selected.transaction.createdAt)],
            selected.transaction.failureReason && ['Reason', selected.transaction.failureReason],
            selected.transaction.reviewedBy && ['Reviewed by', selected.transaction.reviewedBy],
          ]} />
          <div className="mt-4">{selected.risk ? <RiskPanel risk={selected.risk} /> : <p className="text-sm text-slate-500">Not risk-scored (deposit, reversal, or failed a mandatory check).</p>}</div>
          {selected.transaction.status === 'COMPLETED' && REVERSIBLE.includes(selected.transaction.type) && (
            <Button variant="secondary" icon="undo" className="mt-4" onClick={reverse}>Reverse payment</Button>
          )}
        </Modal>
      )}
    </>
  );
}
