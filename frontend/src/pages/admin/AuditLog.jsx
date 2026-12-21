import { useEffect, useState } from 'react';
import { Card, Empty, ErrorBanner, Input, Loading, PageHeader, Pager } from '../../components/ui.jsx';
import { api, dateTime } from '../../services/api.js';

export default function AuditLog() {
  const [action, setAction] = useState('');
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);

  useEffect(() => {
    const q = new URLSearchParams({ page, size: 50 });
    if (query) q.set('action', query);
    api(`/admin/audit-logs?${q}`).then(setData).catch(setError);
  }, [page, query]);

  return (
    <>
      <PageHeader title="Audit log" subtitle="Append-only record of security and money events. Never contains passwords, OTPs or tokens."
                  action={
                    <form onSubmit={(e) => { e.preventDefault(); setPage(0); setQuery(action.trim()); }} className="flex gap-2">
                      <Input placeholder="Filter by action, e.g. LOGIN_FAILED" value={action} onChange={(e) => setAction(e.target.value)} />
                    </form>
                  } />
      <ErrorBanner error={error} />
      <Card>
        {!data ? <Loading /> : data.items.length === 0 ? <Empty>No entries.</Empty> : (
          <div className="-mx-5 overflow-x-auto">
            <table className="w-full min-w-[760px] text-sm">
              <thead className="text-left text-xs uppercase tracking-wide text-slate-500">
                <tr><th className="px-5 py-2">When</th><th className="px-2 py-2">Actor</th><th className="px-2 py-2">Action</th><th className="px-2 py-2">Target</th><th className="px-2 py-2">IP address</th><th className="px-5 py-2">Details</th></tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.items.map((l) => (
                  <tr key={l.id}>
                    <td className="whitespace-nowrap px-5 py-2 text-slate-500">{dateTime(l.createdAt)}</td>
                    <td className="px-2 py-2">{l.actor}</td>
                    <td className="px-2 py-2"><code className="rounded bg-slate-100 px-1.5 py-0.5 text-xs">{l.action}</code></td>
                    <td className="tabular px-2 py-2 text-xs">{l.target}</td>
                    <td className="whitespace-nowrap px-2 py-2 text-xs tabular text-slate-500">{l.ipAddress || (l.actor === 'system' ? 'background job' : '-')}</td>
                    <td className="px-5 py-2 text-xs text-slate-600">{l.details}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <Pager page={page} totalPages={data?.totalPages} onChange={setPage} />
      </Card>
    </>
  );
}
