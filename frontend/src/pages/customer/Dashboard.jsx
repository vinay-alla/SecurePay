import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Amount, Card, Empty, ErrorBanner, Loading, PageHeader, StatusBadge } from '../../components/ui.jsx';
import { useAuth } from '../../context/AuthContext.jsx';
import { api, dateTime, money } from '../../services/api.js';

const shortDate = (d) => new Date(d).toLocaleDateString('en-IN', { day: 'numeric', month: 'short' });

export default function Dashboard() {
  const { user } = useAuth();
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);

  useEffect(() => {
    Promise.all([api('/accounts'), api('/transactions?size=6'), api('/analytics/summary?days=30')])
      .then(([accounts, txns, summary]) => setData({ accounts, txns: txns.items, summary }))
      .catch(setError);
  }, []);

  if (error) return <ErrorBanner error={error} />;
  if (!data) return <Loading />;

  const { accounts, txns, summary } = data;
  const available = accounts.reduce((s, a) => s + Number(a.availableBalance), 0);
  const held = accounts.reduce((s, a) => s + Number(a.heldBalance), 0);
  const chart = summary.daily.map((d) => ({ date: shortDate(d.date), In: Number(d.moneyIn), Out: Number(d.moneyOut) }));
  const maxCategory = Math.max(1, ...summary.byCategory.map((c) => Number(c.amount)));

  return (
    <>
      <PageHeader title={`Hello, ${user.fullName.split(' ')[0]}`} subtitle="Here is where your money stands today."
                  action={<Link to="/app/send" className="rounded-lg bg-brand-700 px-4 py-2 text-sm font-medium text-white hover:bg-brand-800">Send money</Link>} />

      <div className="grid gap-4 md:grid-cols-3">
        <Card>
          <p className="text-sm text-slate-500">Available to spend</p>
          <p className="tabular mt-1 text-3xl font-semibold text-slate-900">{money(available)}</p>
          {held > 0 && <p className="mt-1 text-xs text-orange-700">{money(held)} reserved for pending checks</p>}
        </Card>
        <Card>
          <p className="text-sm text-slate-500">Money in (30 days)</p>
          <p className="tabular mt-1 text-2xl font-semibold text-emerald-700">{money(summary.totalIn)}</p>
        </Card>
        <Card>
          <p className="text-sm text-slate-500">Money out (30 days)</p>
          <p className="tabular mt-1 text-2xl font-semibold text-slate-900">{money(summary.totalOut)}</p>
          <p className="mt-1 text-xs text-slate-500">Largest payment {money(summary.largestPayment)}</p>
        </Card>
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-3">
        <Card title="Daily cash flow" className="lg:col-span-2">
          <div className="h-64">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={chart} margin={{ left: 8, right: 8 }}>
                <CartesianGrid strokeDasharray="3 3" vertical={false} stroke="#e2e8f0" />
                <XAxis dataKey="date" tick={{ fontSize: 11 }} interval="preserveStartEnd" minTickGap={20} />
                <YAxis tick={{ fontSize: 11 }} width={60} tickFormatter={(v) => `₹${v >= 1000 ? `${v / 1000}k` : v}`} />
                <Tooltip formatter={(v) => money(v)} />
                <Bar dataKey="In" fill="#0d9488" radius={[3, 3, 0, 0]} />
                <Bar dataKey="Out" fill="#94a3b8" radius={[3, 3, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        </Card>
        <Card title="Spending by category">
          {summary.byCategory.length === 0 ? <Empty>No spending in the last 30 days.</Empty> : (
            <ul className="space-y-3">
              {summary.byCategory.map((c) => (
                <li key={c.category}>
                  <div className="flex justify-between text-sm">
                    <span className="capitalize text-slate-700">{c.category.toLowerCase()}</span>
                    <span className="tabular text-slate-900">{money(c.amount)}</span>
                  </div>
                  <div className="mt-1 h-1.5 rounded-full bg-slate-100">
                    <div className="h-1.5 rounded-full bg-brand-600" style={{ width: `${(Number(c.amount) / maxCategory) * 100}%` }} />
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-3">
        <Card title="Accounts" action={<Link to="/app/accounts" className="text-sm text-brand-700">Manage</Link>}>
          <ul className="divide-y divide-slate-100">
            {accounts.map((a) => (
              <li key={a.id} className="flex items-center justify-between py-2.5">
                <div>
                  <p className="text-sm font-medium text-slate-900">{a.type === 'SAVINGS' ? 'Savings' : 'Current'}</p>
                  <p className="tabular text-xs text-slate-500">{a.accountNumber}</p>
                </div>
                <div className="text-right">
                  <p className="tabular text-sm font-medium">{money(a.availableBalance)}</p>
                  {a.status !== 'ACTIVE' && <StatusBadge status={a.status} />}
                </div>
              </li>
            ))}
          </ul>
        </Card>
        <Card title="Recent activity" className="lg:col-span-2" action={<Link to="/app/transactions" className="text-sm text-brand-700">View all</Link>}>
          {txns.length === 0 ? <Empty>No transactions yet. Add virtual funds from Accounts to get started.</Empty> : (
            <ul className="divide-y divide-slate-100">
              {txns.map((t) => (
                <li key={t.id}>
                  <Link to={`/app/transactions/${t.id}`} className="flex items-center justify-between gap-3 py-2.5 hover:bg-slate-50">
                    <div className="min-w-0">
                      <p className="truncate text-sm font-medium text-slate-900">{t.description}</p>
                      <p className="text-xs text-slate-500">{dateTime(t.createdAt)}</p>
                    </div>
                    <div className="flex shrink-0 items-center gap-3">
                      {t.status !== 'COMPLETED' && <StatusBadge status={t.status} />}
                      <Amount value={t.amount} direction={t.direction} />
                    </div>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </>
  );
}
