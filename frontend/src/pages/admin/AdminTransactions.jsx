import { useEffect, useState } from 'react';
import RiskPanel from '../../components/RiskPanel.jsx';
import { Card, Empty, ErrorBanner, Loading, Modal, PageHeader, Pager, RiskBadge, Select, StatusBadge } from '../../components/ui.jsx';
import { api, dateTime, money } from '../../services/api.js';

const STATUSES = ['COMPLETED', 'PENDING_VERIFICATION', 'HELD', 'DECLINED', 'FAILED'];
const LEVELS = ['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'];

export default function AdminTransactions() {
  const [filter, setFilter] = useState({ status: '', riskLevel: '' });
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [selected, setSelected] = useState(null);
  const [error, setError] = useState(null);

  useEffect(() => {
    const q = new URLSearchParams({ page, size: 25 });
    if (filter.status) q.set('status', filter.status);
    else if (filter.riskLevel) q.set('riskLevel', filter.riskLevel);
    api(`/admin/transactions?${q}`).then(setData).catch(setError);
  }, [filter, page]);

  const open = (t) => api(`/admin/transactions/${t.id}`).then(setSelected).catch(setError);

  return (
    <>
      <PageHeader title="Transaction monitoring"
                  action={
                    <div className="flex gap-2">
                      <Select value={filter.status} onChange={(e) => { setPage(0); setFilter({ status: e.target.value, riskLevel: '' }); }}>
                        <option value="">Any status</option>
                        {STATUSES.map((s) => <option key={s} value={s}>{s}</option>)}
                      </Select>
                      <Select value={filter.riskLevel} onChange={(e) => { setPage(0); setFilter({ status: '', riskLevel: e.target.value }); }}>
                        <option value="">Any risk</option>
                        {LEVELS.map((s) => <option key={s} value={s}>{s}</option>)}
                      </Select>
                    </div>
                  } />
      <ErrorBanner error={error} />
      <Card>
        {!data ? <Loading /> : data.items.length === 0 ? <Empty>No transactions match.</Empty> : (
          <div className="-mx-5 overflow-x-auto">
            <table className="w-full min-w-[760px] text-sm">
              <thead className="text-left text-xs uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-5 py-2">Date</th><th className="px-2 py-2">Reference</th><th className="px-2 py-2">From &rarr; To</th>
                  <th className="px-2 py-2">Status</th><th className="px-2 py-2">Risk</th><th className="px-5 py-2 text-right">Amount</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.items.map((t) => (
                  <tr key={t.id} className="cursor-pointer hover:bg-slate-50" onClick={() => open(t)}>
                    <td className="whitespace-nowrap px-5 py-2.5 text-slate-500">{dateTime(t.createdAt)}</td>
                    <td className="tabular px-2 py-2.5 text-xs">{t.reference}</td>
                    <td className="px-2 py-2.5 text-xs">{t.fromName} &rarr; {t.toName}<br /><span className="text-slate-400">{t.type}</span></td>
                    <td className="px-2 py-2.5"><StatusBadge status={t.status} /></td>
                    <td className="px-2 py-2.5"><RiskBadge level={t.riskLevel} score={t.riskScore} /></td>
                    <td className="tabular px-5 py-2.5 text-right font-medium">{money(t.amount)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <Pager page={page} totalPages={data?.totalPages} onChange={setPage} />
      </Card>
      {selected && (
        <Modal title={selected.transaction.reference} onClose={() => setSelected(null)}>
          <p className="tabular text-xl font-semibold">{money(selected.transaction.amount)} <StatusBadge status={selected.transaction.status} /></p>
          {selected.transaction.failureReason && <p className="mt-1 text-sm text-rose-700">{selected.transaction.failureReason}</p>}
          <div className="mt-4">{selected.risk ? <RiskPanel risk={selected.risk} /> : <p className="text-sm text-slate-500">Not risk-scored (deposit, or failed a mandatory check).</p>}</div>
        </Modal>
      )}
    </>
  );
}
