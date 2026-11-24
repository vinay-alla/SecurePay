import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Card, Empty, ErrorBanner, Input, Loading, PageHeader, Pager, StatusBadge } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { api, dateTime, money } from '../../services/api.js';

export default function Customers() {
  const { toast, prompt } = useFeedback();
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [filter, setFilter] = useState('');
  const [error, setError] = useState(null);

  const load = useCallback(() => api(`/admin/customers?page=${page}&size=20`).then(setData).catch(setError), [page]);
  useEffect(() => { load(); }, [load]);

  const setStatus = async (account, status) => {
    const reason = await prompt({
      title: `${status === 'FROZEN' ? 'Freeze' : 'Unfreeze'} ${account.accountNumber}?`,
      message: status === 'FROZEN' ? 'Outgoing payments stop immediately. The customer is notified.' : 'Outgoing payments are allowed again. The customer is notified.',
      placeholder: 'Reason (recorded in the audit log)', confirmLabel: status === 'FROZEN' ? 'Freeze' : 'Unfreeze', danger: status === 'FROZEN',
    });
    if (!reason) return;
    try {
      await api(`/admin/accounts/${account.id}/status`, { method: 'PATCH', body: { status, reason } });
      toast(`${account.accountNumber} is now ${status.toLowerCase()}`);
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  const q = filter.trim().toLowerCase();
  const items = (data?.items || []).filter((u) => !q || u.fullName.toLowerCase().includes(q) || u.email.toLowerCase().includes(q)
    || u.accounts.some((a) => a.accountNumber.toLowerCase().includes(q)));

  return (
    <>
      <PageHeader icon="users" title="Customers" subtitle="Freeze accounts under investigation, or unfreeze them once resolved."
                  action={<div className="w-64"><Input placeholder="Filter this page…" value={filter} onChange={(e) => setFilter(e.target.value)} aria-label="Filter customers" /></div>} />
      <ErrorBanner error={error} />
      {!data ? <Loading /> : items.length === 0 ? <Card><Empty icon="users" title="No matching users" /></Card> : (
        <div className="space-y-3">
          {items.map((u) => (
            <Card key={u.id} className="!p-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-3">
                  <span className="flex h-9 w-9 items-center justify-center rounded-full bg-slate-100 text-xs font-semibold text-slate-600">
                    {u.fullName.split(' ').map((p) => p[0]).slice(0, 2).join('').toUpperCase()}
                  </span>
                  <div>
                    <p className="font-medium text-slate-900">{u.fullName}</p>
                    <p className="text-xs text-slate-500">{u.email} · joined {dateTime(u.createdAt)}</p>
                  </div>
                </div>
                {u.locked && <span className="rounded bg-rose-50 px-2 py-0.5 text-xs font-medium text-rose-700">Sign-in locked</span>}
              </div>
              {u.accounts.length > 0 && (
                <ul className="mt-3 divide-y divide-slate-100 rounded-xl border border-slate-100">
                  {u.accounts.map((a) => (
                    <li key={a.id} className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-sm">
                      <span className="tabular text-slate-800">{a.accountNumber} <span className="text-slate-400">{a.type.toLowerCase()}</span></span>
                      <span className="tabular text-slate-700">{money(a.balance)}{Number(a.heldBalance) > 0 && <span className="text-orange-700"> ({money(a.heldBalance)} held)</span>}</span>
                      <span className="flex items-center gap-2">
                        <StatusBadge status={a.status} />
                        <Link to={`/admin/network?account=${a.accountNumber}`} className="text-xs text-brand-700">Network</Link>
                        {a.status === 'ACTIVE' && <Button variant="secondary" className="!py-1" onClick={() => setStatus(a, 'FROZEN')}>Freeze</Button>}
                        {a.status === 'FROZEN' && <Button variant="secondary" className="!py-1" onClick={() => setStatus(a, 'ACTIVE')}>Unfreeze</Button>}
                      </span>
                    </li>
                  ))}
                </ul>
              )}
            </Card>
          ))}
        </div>
      )}
      <Pager page={page} totalPages={data?.totalPages} onChange={setPage} />
    </>
  );
}
