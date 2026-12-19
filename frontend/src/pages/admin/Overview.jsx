import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Bar, BarChart, Cell, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import Icon from '../../components/icons.jsx';
import { Button, Card, Empty, ErrorBanner, Field, Input, Loading, Notice, PageHeader, StatCard, riskColors } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { api, dateTime, money } from '../../services/api.js';

const sevDot = { WARNING: 'bg-amber-500', CRITICAL: 'bg-rose-600', INFO: 'bg-sky-500' };
const healthTone = { UP: 'text-emerald-700 bg-emerald-50', DEGRADED: 'text-amber-700 bg-amber-50', DOWN: 'text-rose-700 bg-rose-50',
  DISABLED: 'text-slate-600 bg-slate-100', NO_MODEL: 'text-amber-700 bg-amber-50' };

function Pill({ label, value }) {
  return (
    <span className="flex items-center justify-between gap-2 rounded-lg border border-slate-200 px-3 py-2 text-sm">
      <span className="text-slate-600">{label}</span>
      <span className={`rounded-full px-2 py-0.5 text-xs font-semibold ${healthTone[value] || healthTone.DISABLED}`}>{value}</span>
    </span>
  );
}

function ReportExport() {
  const { toast } = useFeedback();
  const [today] = useState(() => new Date().toISOString().slice(0, 10));
  const [range, setRange] = useState(() => ({ from: new Date(Date.now() - 30 * 864e5).toISOString().slice(0, 10), to: today }));
  const download = async () => {
    try {
      const res = await api(`/admin/reports/transactions?from=${range.from}&to=${range.to}`, { raw: true });
      const url = URL.createObjectURL(await res.blob());
      const a = document.createElement('a');
      a.href = url;
      a.download = `securepay-transactions-${range.from}-to-${range.to}.csv`;
      a.click();
      URL.revokeObjectURL(url);
      toast('Report downloaded');
    } catch (err) {
      toast(err, 'error');
    }
  };
  return (
    <Card title="Reports" subtitle="Every transaction with status, risk score and reason, as CSV.">
      <div className="flex flex-wrap items-end gap-3">
        <div className="w-40"><Field label="From"><Input type="date" value={range.from} max={range.to} onChange={(e) => setRange({ ...range, from: e.target.value })} /></Field></div>
        <div className="w-40"><Field label="To"><Input type="date" value={range.to} min={range.from} max={today} onChange={(e) => setRange({ ...range, to: e.target.value })} /></Field></div>
        <Button icon="download" onClick={download}>Export CSV</Button>
      </div>
    </Card>
  );
}

export default function Overview() {
  const [stats, setStats] = useState(null);
  const [health, setHealth] = useState(null);
  const [alerts, setAlerts] = useState(null);
  const [recon, setRecon] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => Promise.all([
    api('/admin/stats').then(setStats).catch(quiet ? () => {} : setError),
    api('/admin/health').then(setHealth).catch(() => {}),
    api('/admin/alerts?size=12').then((r) => setAlerts(r.items)).catch(quiet ? () => {} : setError),
  ]), []);

  useEffect(() => {
    load();
    const timer = setInterval(() => load(true), 60_000); // database, ML and scheduler health send no updates
    return () => clearInterval(timer);
  }, [load]);
  useLive(['transactions', 'alerts', 'cases', 'tickets'], load);

  if (!stats) return error ? <ErrorBanner error={error} /> : <Loading rows={6} />;
  const risk = Object.entries(stats.byRiskLevel).map(([level, count]) => ({ level, count }));
  const s = stats.byStatus;

  return (
    <>
      <PageHeader icon="gauge" title="Fraud operations" subtitle="Payments, alerts and cases appear here as they happen." />
      <ErrorBanner error={error} />
      <div className="grid grid-cols-2 gap-3 md:grid-cols-3 lg:grid-cols-6">
        <StatCard label="Customers" value={stats.customers} icon="users" />
        <StatCard label="Transactions" value={stats.transactions} icon="activity" tone="sky" />
        <StatCard label="Awaiting review" value={s.HELD} icon="eye" tone="orange"
                  to={s.HELD > 0 && <Link to="/admin/review" className="text-xs font-medium text-brand-700">Review now →</Link>} />
        <StatCard label="Open cases" value={health?.openCases ?? '–'} icon="flag" tone="rose"
                  to={<Link to="/admin/cases" className="text-xs font-medium text-brand-700">Case queue →</Link>} />
        <StatCard label="Open tickets" value={health?.openTickets ?? '–'} icon="chat" tone="amber"
                  to={<Link to="/admin/support" className="text-xs font-medium text-brand-700">Support desk →</Link>} />
        <StatCard label="Customer deposits" value={money(stats.totalCustomerBalance)} icon="wallet" tone="emerald" />
      </div>

      <div className="mt-4 grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card title="System health" subtitle={health ? `Checked ${dateTime(health.checkedAt)}` : ''}
              action={health && <span className={`rounded-full px-2.5 py-1 text-xs font-semibold ${healthTone[health.status]}`}>{health.status}</span>}>
          {!health ? <Loading rows={3} /> : (
            <div className="space-y-2">
              <Pill label="Database" value={health.database} />
              <Pill label="ML service" value={health.mlService} />
              <Pill label="Scheduler" value={health.schedulerLastRun ? 'UP' : 'DISABLED'} />
              <p className="pt-1 text-xs text-slate-500">
                {health.schedulerLastRun ? `Scheduler last ran ${dateTime(health.schedulerLastRun)}.` : 'Scheduler has not run yet.'}
                {health.mlService !== 'UP' && ' Without ML, decisions use rules and behaviour only.'}
              </p>
            </div>
          )}
        </Card>
        <Card title="Risk distribution">
          <div className="h-48">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={risk} layout="vertical" margin={{ left: 10, right: 20 }}>
                <XAxis type="number" allowDecimals={false} tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} />
                <YAxis type="category" dataKey="level" tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} width={70} />
                <Tooltip contentStyle={{ background: 'var(--color-surface)', border: '1px solid var(--color-slate-200)', borderRadius: 8 }} />
                <Bar dataKey="count" radius={[0, 4, 4, 0]}>
                  {risk.map((r) => <Cell key={r.level} fill={riskColors[r.level]} />)}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        </Card>
        <Card title="Transaction outcomes">
          <ul className="space-y-2 text-sm">
            {Object.entries(s).map(([k, v]) => (
              <li key={k} className="flex justify-between"><span className="text-slate-600">{k.replaceAll('_', ' ').toLowerCase()}</span><span className="tabular font-medium text-slate-900">{v}</span></li>
            ))}
          </ul>
        </Card>
      </div>

      <div className="mt-4 grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card title="Live alerts" className="lg:col-span-2">
          {!alerts ? <Loading /> : alerts.length === 0 ? <Empty icon="bell">No warnings yet.</Empty> : (
            <ul className="max-h-72 divide-y divide-slate-100 overflow-y-auto">
              {alerts.map((a) => (
                <li key={a.id} className="flex gap-3 py-2">
                  <span className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${sevDot[a.severity]}`} />
                  <div>
                    <p className="text-sm text-slate-800">{a.message}</p>
                    <p className="text-xs text-slate-500">{a.type.replaceAll('_', ' ').toLowerCase()} · {dateTime(a.createdAt)}</p>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Card>
        <Card title="Ledger reconciliation"
              action={<Button variant="secondary" icon="refresh" onClick={() => api('/admin/reconciliation').then(setRecon).catch(setError)}>Run</Button>}>
          {!recon ? (
            <p className="text-sm text-slate-500">Proves debits equal credits, every balance matches its ledger entries and all balances sum to zero.</p>
          ) : (
            <div className="space-y-2">
              <Notice tone={recon.balanced ? 'success' : 'danger'}>
                {recon.balanced ? 'Books are balanced.' : `${recon.problems.length} problem(s) found.`}
              </Notice>
              <p className="tabular text-xs text-slate-500">Debits {money(recon.totalDebits)} · Credits {money(recon.totalCredits)}</p>
              {recon.problems.map((p) => <p key={p} className="text-sm text-rose-700">{p}</p>)}
            </div>
          )}
        </Card>
      </div>
      <div className="mt-4"><ReportExport /></div>
      <p className="mt-6 flex items-center gap-1.5 text-xs text-slate-400"><Icon name="info" className="h-3.5 w-3.5" /> Customer counts include merchants and simulation users.</p>
    </>
  );
}
