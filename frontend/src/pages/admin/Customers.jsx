import { useCallback, useEffect, useState } from 'react';
import { Button, Card, Empty, ErrorBanner, Loading, PageHeader, Pager, StatusBadge } from '../../components/ui.jsx';
import { api, dateTime, money } from '../../services/api.js';

export default function Customers() {
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback(() => api(`/admin/customers?page=${page}&size=20`).then(setData).catch(setError), [page]);
  useEffect(() => { load(); }, [load]);

  const setStatus = async (account, status) => {
    const reason = window.prompt(`Reason for setting ${account.accountNumber} to ${status}? (recorded in the audit log)`);
    if (!reason) return;
    setError(null);
    try {
      await api(`/admin/accounts/${account.id}/status`, { method: 'PATCH', body: { status, reason } });
      load();
    } catch (err) {
      setError(err);
    }
  };

  return (
    <>
      <PageHeader title="Customers" subtitle="Freeze accounts under investigation, or unfreeze them once resolved." />
      <ErrorBanner error={error} />
      {!data ? <Loading /> : data.items.length === 0 ? <Card><Empty>No users.</Empty></Card> : (
        <div className="space-y-3">
          {data.items.map((u) => (
            <Card key={u.id} className="!p-4">
              <div className="flex flex-wrap items-baseline justify-between gap-2">
                <div>
                  <p className="font-medium text-slate-900">{u.fullName}</p>
                  <p className="text-xs text-slate-500">{u.email} &middot; joined {dateTime(u.createdAt)}</p>
                </div>
                {u.locked && <span className="rounded bg-rose-50 px-2 py-0.5 text-xs font-medium text-rose-700">Sign-in locked</span>}
              </div>
              {u.accounts.length > 0 && (
                <ul className="mt-3 divide-y divide-slate-100 rounded-lg border border-slate-100">
                  {u.accounts.map((a) => (
                    <li key={a.id} className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-sm">
                      <span className="tabular">{a.accountNumber} <span className="text-slate-400">{a.type.toLowerCase()}</span></span>
                      <span className="tabular">{money(a.balance)}{Number(a.heldBalance) > 0 && <span className="text-orange-700"> ({money(a.heldBalance)} held)</span>}</span>
                      <span className="flex items-center gap-2">
                        <StatusBadge status={a.status} />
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
