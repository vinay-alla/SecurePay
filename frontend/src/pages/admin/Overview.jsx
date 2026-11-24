import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Bar, BarChart, Cell, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Button, Card, Empty, ErrorBanner, Loading, Notice, PageHeader, riskColors } from '../../components/ui.jsx';
import { api, dateTime, money } from '../../services/api.js';

const sevDot = { WARNING: 'bg-amber-500', CRITICAL: 'bg-rose-600', INFO: 'bg-sky-500' };

export default function Overview() {
  const [stats, setStats] = useState(null);
  const [alerts, setAlerts] = useState(null);
  const [recon, setRecon] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback(() => {
    api('/admin/stats').then(setStats).catch(setError);
    api('/admin/alerts?size=12').then((r) => setAlerts(r.items)).catch(setError);
  }, []);

  useEffect(() => {
    load();
    const timer = setInterval(load, 10000); // simple polling keeps the fraud feed fresh
    return () => clearInterval(timer);
  }, [load]);

  if (!stats) return error ? <ErrorBanner error={error} /> : <Loading />;

  const risk = Object.entries(stats.byRiskLevel).map(([level, count]) => ({ level, count }));
  const s = stats.byStatus;
  const tiles = [
    ['Customers', stats.customers],
    ['Transactions', stats.transactions],
    ['Awaiting review', s.HELD, '/admin/review'],
    ['Declined', s.DECLINED],
    ['Awaiting OTP', s.PENDING_VERIFICATION],
    ['Customer deposits', money(stats.totalCustomerBalance)],
  ];

  return (
    <>
      <PageHeader title="Fraud operations" subtitle="Refreshes every 10 seconds." />
      <ErrorBanner error={error} />
      <div className="grid grid-cols-2 gap-4 md:grid-cols-3 lg:grid-cols-6">
        {tiles.map(([label, value, to]) => (
          <Card key={label} className="!p-4">
            <p className="text-xs text-slate-500">{label}</p>
            <p className="tabular mt-1 break-words text-lg font-semibold text-slate-900">{value}</p>
            {to && value > 0 && <Link to={to} className="text-xs text-brand-700">Review now</Link>}
          </Card>
        ))}
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-3">
        <Card title="Risk distribution (scored transactions)">
          <div className="h-56">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={risk} layout="vertical" margin={{ left: 10, right: 20 }}>
                <XAxis type="number" allowDecimals={false} tick={{ fontSize: 11 }} />
                <YAxis type="category" dataKey="level" tick={{ fontSize: 11 }} width={70} />
                <Tooltip />
                <Bar dataKey="count" radius={[0, 4, 4, 0]}>
                  {risk.map((r) => <Cell key={r.level} fill={riskColors[r.level]} />)}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        </Card>

        <Card title="Live alerts" className="lg:col-span-2">
          {!alerts ? <Loading /> : alerts.length === 0 ? <Empty>No warnings yet.</Empty> : (
            <ul className="max-h-64 divide-y divide-slate-100 overflow-y-auto">
              {alerts.map((a) => (
                <li key={a.id} className="flex gap-3 py-2">
                  <span className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${sevDot[a.severity]}`} />
                  <div>
                    <p className="text-sm text-slate-800">{a.message}</p>
                    <p className="text-xs text-slate-500">{a.type.replaceAll('_', ' ').toLowerCase()} &middot; {dateTime(a.createdAt)}</p>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <Card title="Ledger reconciliation" className="mt-4"
            action={<Button variant="secondary" onClick={() => api('/admin/reconciliation').then(setRecon).catch(setError)}>Run check</Button>}>
        {!recon ? (
          <p className="text-sm text-slate-500">Verifies that debits equal credits, every balance matches its ledger entries, and all balances sum to zero.</p>
        ) : (
          <div className="space-y-2">
            <Notice tone={recon.balanced ? 'success' : 'danger'}>
              {recon.balanced ? 'Books are balanced.' : `${recon.problems.length} problem(s) found.`}
              {' '}Debits {money(recon.totalDebits)} &middot; Credits {money(recon.totalCredits)} &middot; checked {dateTime(recon.checkedAt)}
            </Notice>
            {recon.problems.map((p) => <p key={p} className="text-sm text-rose-700">{p}</p>)}
          </div>
        )}
      </Card>
    </>
  );
}
