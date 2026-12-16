import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Card, Empty, ErrorBanner, Loading, PageHeader, Pager } from '../../components/ui.jsx';
import { api, dateTime } from '../../services/api.js';
import { useLive } from '../../context/Live.jsx';
import Icon from '../../components/icons.jsx';

const dot = { INFO: 'bg-sky-500', WARNING: 'bg-amber-500', CRITICAL: 'bg-rose-600' };

export default function Notifications() {
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => api(`/alerts?page=${page}&size=20`).then(setData).catch(quiet ? () => {} : setError), [page]);
  useEffect(() => { load(); }, [load]);
  useLive(['alerts'], load);

  const readAll = async () => {
    await api('/alerts/read-all', { method: 'POST' }).catch(setError);
    load();
  };

  return (
    <>
      <PageHeader icon="bell" title="Notifications" subtitle="Security alerts and updates about your money."
                  action={<Button variant="secondary" onClick={readAll}>Mark all as read</Button>} />
      <ErrorBanner error={error} />
      <Card>
        {!data ? <Loading /> : data.items.length === 0 ? <Empty>You are all caught up.</Empty> : (
          <ul className="divide-y divide-slate-100">
            {data.items.map((a) => (
              <li key={a.id} className={`flex gap-3 py-3 ${a.read ? 'opacity-60' : ''}`}>
                <span className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${dot[a.severity]}`} />
                <div className="flex-1">
                  <p className="text-sm text-slate-900">{a.message}</p>
                  <p className="mt-0.5 flex flex-wrap items-center gap-x-1 text-xs text-slate-500">
                    {a.channels?.split(',').filter((c) => c !== 'IN_APP').map((c) => (
                      <span key={c} className="inline-flex items-center gap-0.5 rounded bg-slate-100 px-1.5 text-[10px] font-medium text-slate-600" title={`Also sent by ${c.toLowerCase()} (simulated)`}>
                        <Icon name={c === 'SMS' ? 'phone' : 'mail'} className="h-3 w-3" />{c}
                      </span>
                    ))}
                    {a.type.replaceAll('_', ' ').toLowerCase()} &middot; {dateTime(a.createdAt)}
                    {a.transactionId && <> &middot; <Link className="text-brand-700" to={`/app/transactions/${a.transactionId}`}>view transaction</Link></>}
                  </p>
                </div>
              </li>
            ))}
          </ul>
        )}
        <Pager page={page} totalPages={data?.totalPages} onChange={setPage} />
      </Card>
    </>
  );
}
