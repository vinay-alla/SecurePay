import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import Icon from '../../components/icons.jsx';
import { Amount, Button, Card, Empty, ErrorBanner, Input, Loading, Notice, PageHeader, Progress, StatusBadge } from '../../components/ui.jsx';
import { useAuth } from '../../context/AuthContext.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, dateTime, money } from '../../services/api.js';

const shortDate = (d) => new Date(d).toLocaleDateString('en-IN', { day: 'numeric', month: 'short' });

const quickActions = [
  { to: '/app/send', icon: 'send', label: 'Send money', tone: 'bg-brand-50 text-brand-700' },
  { to: '/app/payments', icon: 'receipt', label: 'Pay a bill', tone: 'bg-sky-50 text-sky-700' },
  { to: '/app/qr', icon: 'qr', label: 'Scan & pay', tone: 'bg-violet-50 text-violet-700' },
  { to: '/app/cards', icon: 'card', label: 'Cards', tone: 'bg-amber-50 text-amber-700' },
  { to: '/app/schedules', icon: 'calendar', label: 'Schedule', tone: 'bg-emerald-50 text-emerald-700' },
  { to: '/app/support', icon: 'help', label: 'Get help', tone: 'bg-rose-50 text-rose-700' },
];

function EmailVerification() {
  const { user, updateUser } = useAuth();
  const { toast } = useFeedback();
  const [challenge, setChallenge] = useState(null);
  const [code, setCode] = useState('');
  const [error, setError] = useState(null);
  if (!user || user.emailVerified) return null;

  const send = async () => {
    setError(null);
    try {
      setChallenge(await api('/auth/verify-email/resend', { method: 'POST' }));
    } catch (err) {
      setError(err);
    }
  };
  const verify = async (e) => {
    e.preventDefault();
    setError(null);
    try {
      updateUser(await api('/auth/verify-email', { method: 'POST', body: { challenge: challenge.challenge, code } }));
      toast('Email verified. Thank you!');
    } catch (err) {
      setError(err);
    }
  };

  return (
    <div className="mb-6 rounded-2xl border border-amber-200 bg-amber-50 p-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="flex items-center gap-2 text-sm text-amber-800">
          <Icon name="mail" className="h-5 w-5" /> Verify <b>{user.email}</b> so we can reach you about suspicious activity.
        </p>
        {!challenge && <Button variant="secondary" onClick={send}>Send code</Button>}
      </div>
      {challenge && (
        <form onSubmit={verify} className="mt-3 flex flex-wrap items-center gap-2">
          {challenge.demoCode && <span className="text-xs text-amber-800">Simulated email code: <b className="tabular">{challenge.demoCode}</b></span>}
          <div className="w-36"><Input inputMode="numeric" maxLength={6} value={code} placeholder="6-digit code" aria-label="Email code"
                                        onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} /></div>
          <Button type="submit" disabled={code.length !== 6}>Verify</Button>
        </form>
      )}
      {error && <p className="mt-2 text-sm text-rose-700">{error.message}</p>}
    </div>
  );
}

function HealthRing({ score }) {
  const r = 34;
  const c = 2 * Math.PI * r;
  const color = score >= 80 ? '#059669' : score >= 60 ? '#22d3ee' : score >= 40 ? '#d97706' : '#e11d48';
  return (
    <svg viewBox="0 0 80 80" className="h-24 w-24 shrink-0" role="img" aria-label={`Health score ${score} out of 100`}>
      <circle cx="40" cy="40" r={r} fill="none" stroke="currentColor" className="text-slate-100" strokeWidth="8" />
      <circle cx="40" cy="40" r={r} fill="none" stroke={color} strokeWidth="8" strokeLinecap="round"
              strokeDasharray={`${(score / 100) * c} ${c}`} transform="rotate(-90 40 40)" />
      <text x="40" y="45" textAnchor="middle" className="fill-slate-900 text-lg font-semibold">{score}</text>
    </svg>
  );
}

export default function Dashboard() {
  const { user } = useAuth();
  const t = useT();
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);

  useEffect(() => {
    Promise.all([api('/accounts'), api('/transactions?size=6'), api('/analytics/summary?days=30'), api('/analytics/health')])
      .then(([accounts, txns, summary, health]) => setData({ accounts, txns: txns.items, summary, health }))
      .catch(setError);
  }, []);

  if (error) return <ErrorBanner error={error} />;
  if (!data) return <Loading rows={6} />;

  const { accounts, txns, summary, health } = data;
  const available = accounts.reduce((s, a) => s + Number(a.availableBalance), 0);
  const held = accounts.reduce((s, a) => s + Number(a.heldBalance), 0);
  const chart = summary.daily.map((d) => ({ date: shortDate(d.date), In: Number(d.moneyIn), Out: Number(d.moneyOut) }));
  const maxCategory = Math.max(1, ...summary.byCategory.map((c) => Number(c.amount)));
  const pending = txns.filter((x) => x.status === 'PENDING_VERIFICATION' && x.direction === 'DEBIT');

  return (
    <>
      <PageHeader title={`${t('dash.hello')}, ${user.fullName.split(' ')[0]}`} subtitle={t('dash.subtitle')} />
      <EmailVerification />
      {pending.length > 0 && (
        <div className="mb-6">
          <Notice tone="warning" icon="key">
            {pending.length} payment{pending.length > 1 ? 's are' : ' is'} waiting for your one-time code.{' '}
            <Link className="font-semibold underline" to={`/app/transactions/${pending[0].id}`}>Verify now</Link>
          </Notice>
        </div>
      )}

      <div className="grid gap-4 lg:grid-cols-3">
        <div className="hud grid-overlay relative overflow-hidden rounded-2xl border border-cyan-400/25 bg-[#040b14] p-6 text-white shadow-[0_0_40px_-16px_rgb(34_211_238/0.7)] lg:col-span-2">
          <div className="absolute -right-10 -top-16 h-56 w-56 rounded-full bg-cyan-500/20 blur-3xl" />
          <div className="relative flex flex-wrap items-start justify-between gap-3">
            <p className="font-mono text-xs uppercase tracking-[0.2em] text-cyan-300">{t('dash.available')}</p>
            <span className="inline-flex items-center gap-1.5 rounded-full border border-emerald-400/30 bg-emerald-400/10 px-2.5 py-0.5 font-mono text-[10px] text-emerald-300">
              <span className="h-1.5 w-1.5 rounded-full bg-emerald-400 animate-pulse-dot" />
              {accounts.some((a) => a.status === 'FROZEN') ? 'ACCOUNT LOCKED' : 'PROTECTION ACTIVE'}
            </span>
          </div>
          <p className="tabular relative mt-1 text-4xl font-semibold tracking-tight neon-text">{money(available)}</p>
          {held > 0 && <p className="relative mt-1 font-mono text-xs text-amber-300">{money(held)} reserved · pending security checks</p>}
          <div className="relative mt-6 grid grid-cols-3 gap-4 text-sm">
            <div><p className="text-xs text-cyan-200/70">{t('dash.in')}</p><p className="tabular text-lg font-semibold">{money(summary.totalIn)}</p></div>
            <div><p className="text-xs text-cyan-200/70">{t('dash.out')}</p><p className="tabular text-lg font-semibold">{money(summary.totalOut)}</p></div>
            <div>
              <p className="text-xs text-cyan-200/70">Checks pending</p>
              <p className={`tabular text-lg font-semibold ${pending.length ? 'text-amber-300' : 'text-emerald-300'}`}>{pending.length}</p>
            </div>
          </div>
        </div>
        <Card title={t('dash.health')} subtitle={health.rating}>
          <div className="flex items-center gap-4">
            <HealthRing score={health.score} />
            <ul className="flex-1 space-y-2">
              {health.factors.map((f) => (
                <li key={f.name}>
                  <div className="flex justify-between text-xs"><span className="text-slate-600">{f.name}</span><span className="tabular text-slate-500">{f.score}/{f.max}</span></div>
                  <Progress value={(f.score / f.max) * 100} tone="bg-brand-600" />
                </li>
              ))}
            </ul>
          </div>
          <p className="mt-3 text-xs text-slate-500">{health.factors.find((f) => f.score < f.max)?.advice || 'Everything looks great.'}</p>
        </Card>
      </div>

      <h2 className="sr-only">{t('dash.quick')}</h2>
      <div className="mt-4 grid grid-cols-3 gap-3 sm:grid-cols-6">
        {quickActions.map((a) => (
          <Link key={a.to} to={a.to} className="group flex flex-col items-center gap-2 rounded-2xl border border-slate-200 bg-surface p-3 text-center shadow-sm transition hover:-translate-y-0.5 hover:shadow-md">
            <span className={`flex h-10 w-10 items-center justify-center rounded-xl ${a.tone}`}><Icon name={a.icon} /></span>
            <span className="text-xs font-medium text-slate-700">{a.label}</span>
          </Link>
        ))}
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-3">
        <Card title={t('dash.cashflow')} className="lg:col-span-2">
          <div className="h-64">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={chart} margin={{ left: 8, right: 8 }}>
                <CartesianGrid strokeDasharray="3 3" vertical={false} stroke="var(--color-slate-200)" />
                <XAxis dataKey="date" tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} interval="preserveStartEnd" minTickGap={20} />
                <YAxis tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} width={60} tickFormatter={(v) => `₹${v >= 1000 ? `${v / 1000}k` : v}`} />
                <Tooltip formatter={(v) => money(v)} contentStyle={{ background: 'var(--color-surface)', border: '1px solid var(--color-slate-200)', borderRadius: 8 }} />
                <Bar dataKey="In" fill="#22d3ee" radius={[3, 3, 0, 0]} />
                <Bar dataKey="Out" fill="#a78bfa" radius={[3, 3, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        </Card>
        <Card title={t('dash.byCategory')} action={<Link to="/app/planning" className="text-sm text-brand-700">Budgets</Link>}>
          {summary.byCategory.length === 0 ? <Empty icon="pie">No spending in the last 30 days.</Empty> : (
            <ul className="space-y-3">
              {summary.byCategory.map((c) => (
                <li key={c.category}>
                  <div className="flex justify-between text-sm">
                    <span className="capitalize text-slate-700">{c.category.toLowerCase()}</span>
                    <span className="tabular text-slate-900">{money(c.amount)}</span>
                  </div>
                  <div className="mt-1"><Progress value={(Number(c.amount) / maxCategory) * 100} tone="bg-brand-600" /></div>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <div className="mt-4 grid gap-4 lg:grid-cols-3">
        <Card title="Accounts" action={<Link to="/app/accounts" className="text-sm text-brand-700">{t('common.manage')}</Link>}>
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
        <Card title={t('dash.recent')} className="lg:col-span-2" action={<Link to="/app/transactions" className="text-sm text-brand-700">{t('common.viewAll')}</Link>}>
          {txns.length === 0 ? (
            <Empty icon="list" title="No transactions yet" action={<Link to="/app/accounts" className="text-sm font-medium text-brand-700">Add virtual funds</Link>} />
          ) : (
            <ul className="divide-y divide-slate-100">
              {txns.map((x) => (
                <li key={x.id}>
                  <Link to={`/app/transactions/${x.id}`} className="-mx-2 flex items-center justify-between gap-3 rounded-lg px-2 py-2.5 hover:bg-slate-50">
                    <span className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-full ${x.direction === 'CREDIT' ? 'bg-emerald-50 text-emerald-700' : 'bg-slate-100 text-slate-600'}`}>
                      <Icon name={x.direction === 'CREDIT' ? 'arrowDownLeft' : 'arrowUpRight'} className="h-4 w-4" />
                    </span>
                    <div className="min-w-0 flex-1">
                      <p className="truncate text-sm font-medium text-slate-900">{x.description}</p>
                      <p className="text-xs text-slate-500">{dateTime(x.createdAt)}</p>
                    </div>
                    <div className="flex shrink-0 items-center gap-3">
                      {x.status !== 'COMPLETED' && <StatusBadge status={x.status} />}
                      <Amount value={x.amount} direction={x.direction} />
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
