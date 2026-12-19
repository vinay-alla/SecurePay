import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import Avatar from '../../components/Avatar.jsx';
import Icon from '../../components/icons.jsx';
import { usePin } from '../../components/Pin.jsx';
import { Amount, Button, Card, Empty, ErrorBanner, Input, Loading, Notice, Progress, StatusBadge } from '../../components/ui.jsx';
import { useAuth } from '../../context/AuthContext.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, dateTime, money, moneyShort, timeAgo } from '../../services/api.js';

const shortDate = (d) => new Date(d).toLocaleDateString('en-IN', { day: 'numeric', month: 'short' });

const actions = [
  { to: '/app/qr', icon: 'qr', label: 'Scan & pay', tone: 'bg-indigo-100 text-indigo-700' },
  { to: '/app/pay', icon: 'users', label: 'Pay contacts', tone: 'bg-violet-100 text-violet-700' },
  { to: '/app/pay?mode=phone', icon: 'phone', label: 'To mobile no.', tone: 'bg-sky-100 text-sky-700' },
  { to: '/app/pay?mode=bank', icon: 'wallet', label: 'To bank a/c', tone: 'bg-emerald-100 text-emerald-700' },
  { to: '/app/requests?new=1', icon: 'arrowDownLeft', label: 'Request money', tone: 'bg-amber-100 text-amber-800' },
  { to: '/app/payments', icon: 'receipt', label: 'Pay bills', tone: 'bg-rose-100 text-rose-700' },
  { to: '/app/payments?biller=mobile', icon: 'phone', label: 'Recharge', tone: 'bg-teal-100 text-teal-700' },
  { to: '/app/cards', icon: 'card', label: 'Cards', tone: 'bg-fuchsia-100 text-fuchsia-700' },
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
      updateUser({ ...(await api('/auth/verify-email', { method: 'POST', body: { challenge: challenge.challenge, code } })), pinSet: user.pinSet });
      toast('Email verified. Thank you!');
    } catch (err) {
      setError(err);
    }
  };

  return (
    <div className="rounded-2xl border border-amber-200 bg-amber-50 p-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="flex items-center gap-2 text-sm text-amber-800">
          <Icon name="mail" className="h-5 w-5" /> Verify <b>{user.email}</b> so we can reach you about suspicious activity.
        </p>
        {!challenge && <Button variant="secondary" onClick={send}>Send code</Button>}
      </div>
      {challenge && (
        <form onSubmit={verify} className="mt-3 flex flex-wrap items-center gap-2">
          {challenge.demoCode ? <span className="text-xs text-amber-800">Email isn&apos;t set up for this address, so here is the code: <b className="tabular">{challenge.demoCode}</b></span>
            : <span className="text-xs text-amber-800">{challenge.message}</span>}
          <div className="w-36"><Input inputMode="numeric" maxLength={6} value={code} placeholder="6-digit code" aria-label="Email code"
                                        onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} /></div>
          <Button type="submit" disabled={code.length !== 6}>Verify</Button>
        </form>
      )}
      {error && <p className="mt-2 text-sm text-rose-700">{error.message}</p>}
    </div>
  );
}

function BalanceSheet({ accounts, onClose }) {
  const total = accounts.reduce((s, a) => s + Number(a.availableBalance), 0);
  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center bg-slate-900/50 p-0 animate-in sm:items-center sm:p-4" onClick={onClose}>
      <div role="dialog" aria-modal="true" aria-label="Account balances" className="w-full rounded-t-3xl bg-surface p-6 shadow-2xl animate-slide sm:max-w-md sm:rounded-3xl" onClick={(e) => e.stopPropagation()}>
        <div className="mx-auto mb-5 flex h-16 w-16 items-center justify-center rounded-full bg-emerald-100 text-emerald-700 animate-pop"><Icon name="check" className="h-8 w-8" /></div>
        <p className="text-center text-sm text-slate-500">Total available</p>
        <p className="tabular text-center text-4xl font-bold text-slate-900">{money(total)}</p>
        <ul className="mt-5 divide-y divide-slate-100 rounded-2xl border border-slate-200">
          {accounts.map((a) => (
            <li key={a.id} className="flex items-center justify-between px-4 py-3">
              <div>
                <p className="text-sm font-medium text-slate-800">{a.type === 'SAVINGS' ? 'Savings' : 'Current'} account</p>
                <p className="tabular text-xs text-slate-500">{a.accountNumber}</p>
              </div>
              <div className="text-right">
                <p className="tabular font-semibold text-slate-900">{money(a.availableBalance)}</p>
                {Number(a.heldBalance) > 0 && <p className="tabular text-xs text-amber-700">{money(a.heldBalance)} on hold</p>}
              </div>
            </li>
          ))}
        </ul>
        <Button className="mt-5 w-full" onClick={onClose}>Done</Button>
      </div>
    </div>
  );
}

export default function Dashboard() {
  const { user } = useAuth();
  const t = useT();
  const navigate = useNavigate();
  const { toast } = useFeedback();
  const { requestPin, pinElement } = usePin();
  const [data, setData] = useState(null);
  const [balances, setBalances] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback((quiet) =>
    Promise.all([api('/pay/profile'), api('/pay/contacts'), api('/pay/requests'), api('/transactions?size=6'),
      api('/analytics/summary?days=30'), api('/analytics/health')])
      .then(([profile, contacts, requests, txns, summary, health]) =>
        setData({ profile, contacts, requests, txns: txns.items, summary, health }))
      .catch(quiet ? () => {} : setError), []);
  useEffect(() => { load(); }, [load]);
  useLive(['transactions', 'requests'], load);

  if (error) return <ErrorBanner error={error} />;
  if (!data) return <Loading rows={6} />;

  const { profile, contacts, requests, txns, summary, health } = data;
  const people = contacts.filter((c) => !c.merchant && !c.blocked).slice(0, 8);
  const pendingIn = requests.incoming.filter((r) => r.status === 'PENDING');
  const pendingOtp = txns.filter((x) => x.status === 'PENDING_VERIFICATION' && x.direction === 'DEBIT');
  const chart = summary.daily.map((d) => ({ date: shortDate(d.date), In: Number(d.moneyIn), Out: Number(d.moneyOut) }));
  const maxCategory = Math.max(1, ...summary.byCategory.map((c) => Number(c.amount)));

  const checkBalance = async () => {
    try {
      const result = await requestPin({ title: 'Check balance', onPin: (pin) => api('/pay/balance', { method: 'POST', body: { pin } }) });
      if (result) setBalances(result);
    } catch (err) {
      toast(err, 'error');
    }
  };

  const copyId = () => navigator.clipboard?.writeText(profile.payId).then(() => toast('Pay ID copied'), () => {});

  return (
    <div className="space-y-6">
      {pinElement}
      {balances && <BalanceSheet accounts={balances} onClose={() => setBalances(null)} />}

      {/* Hero: who you are and how to get paid */}
      <section className="brand-gradient relative overflow-hidden rounded-3xl p-6 text-white shadow-xl shadow-indigo-500/20 md:p-8">
        <div className="blob -right-16 -top-20 h-64 w-64 bg-fuchsia-400/40" />
        <div className="blob -bottom-24 left-10 h-56 w-56 bg-indigo-300/30" />
        <div className="relative flex flex-wrap items-start justify-between gap-4">
          <div>
            <p className="text-sm text-indigo-100">{t('dash.hello')},</p>
            <h1 className="text-2xl font-bold md:text-3xl">{user.fullName}</h1>
            <button onClick={copyId} className="mt-3 inline-flex items-center gap-2 rounded-full bg-white/15 px-3 py-1.5 text-sm font-medium backdrop-blur hover:bg-white/25">
              <Icon name="sparkles" className="h-4 w-4" /> {profile.payId} <Icon name="copy" className="h-3.5 w-3.5 opacity-80" />
            </button>
          </div>
          <div className="flex gap-2">
            <Link to="/app/qr?tab=receive" className="inline-flex items-center gap-2 rounded-2xl bg-white/15 px-4 py-2.5 text-sm font-semibold backdrop-blur hover:bg-white/25">
              <Icon name="qr" className="h-5 w-5" /> My QR
            </Link>
            <button onClick={checkBalance} className="inline-flex items-center gap-2 rounded-2xl bg-white px-4 py-2.5 text-sm font-semibold text-indigo-700 shadow hover:bg-indigo-50">
              <Icon name="eye" className="h-5 w-5" /> Check balance
            </button>
          </div>
        </div>
        <div className="relative mt-6 flex flex-wrap items-center gap-2 text-xs">
          <span className="inline-flex items-center gap-1.5 rounded-full bg-emerald-400/20 px-2.5 py-1 font-semibold text-emerald-100">
            <span className="h-1.5 w-1.5 rounded-full bg-emerald-300 animate-pulse-dot" /> Fraud Shield on
          </span>
          {!profile.pinSet && (
            <Link to="/app/security" className="inline-flex items-center gap-1.5 rounded-full bg-amber-300/25 px-2.5 py-1 font-semibold text-amber-100">
              <Icon name="key" className="h-3.5 w-3.5" /> Set your payment PIN
            </Link>
          )}
          {profile.phone && <span className="rounded-full bg-white/10 px-2.5 py-1 text-indigo-100">Pay me on {profile.phone}</span>}
        </div>
      </section>

      <EmailVerification />

      {pendingOtp.length > 0 && (
        <Notice tone="warning" icon="key">
          {pendingOtp.length} payment{pendingOtp.length > 1 ? 's are' : ' is'} waiting for your one-time code.{' '}
          <Link className="font-semibold underline" to={`/app/transactions/${pendingOtp[0].id}`}>Verify now</Link>
        </Notice>
      )}

      {/* Quick actions */}
      <Card title="Money transfers" padded>
        <div className="grid grid-cols-4 gap-3 sm:gap-4">
          {actions.map((a) => (
            <Link key={a.label} to={a.to} className="group flex flex-col items-center gap-2 rounded-2xl p-2 text-center transition hover:bg-slate-50">
              <span className={`flex h-12 w-12 items-center justify-center rounded-2xl transition group-hover:scale-105 ${a.tone}`}><Icon name={a.icon} className="h-6 w-6" /></span>
              <span className="text-xs font-medium leading-tight text-slate-700">{a.label}</span>
            </Link>
          ))}
        </div>
      </Card>

      {/* Pending money requests, with the "paying deducts money" warning */}
      {pendingIn.length > 0 && (
        <Card title="Requests waiting for you" action={<Link to="/app/requests" className="text-sm font-medium text-brand-600">See all</Link>}>
          <ul className="space-y-2">
            {pendingIn.slice(0, 3).map((r) => (
              <li key={r.id} className={`flex items-center gap-3 rounded-2xl border p-3 ${r.otherReportCount > 0 ? 'border-rose-200 bg-rose-50' : 'border-slate-200'}`}>
                <Avatar name={r.otherName} id={r.otherUserId} danger={r.otherReportCount > 0} size="sm" />
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-medium text-slate-900">{r.otherName} requested <span className="tabular">{moneyShort(r.amount)}</span></p>
                  <p className={`truncate text-xs ${r.otherReportCount > 0 ? 'font-medium text-rose-700' : 'text-slate-500'}`}>
                    {r.otherReportCount > 0 ? `Reported as a scammer by ${r.otherReportCount} customers` : r.note || timeAgo(r.createdAt)}
                  </p>
                </div>
                <Button variant="secondary" onClick={() => navigate('/app/requests')}>Review</Button>
              </li>
            ))}
          </ul>
          <p className="mt-3 flex items-center gap-1.5 text-xs text-slate-500"><Icon name="info" className="h-3.5 w-3.5" /> Paying a request takes money out of your account. You never need to pay to receive money.</p>
        </Card>
      )}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        {/* People */}
        <Card title="People" className="lg:col-span-2" action={<Link to="/app/people" className="text-sm font-medium text-brand-600">{t('common.viewAll')}</Link>}>
          {people.length === 0 ? (
            <Empty icon="users" title="No contacts yet" action={<Link to="/app/pay" className="text-sm font-medium text-brand-600">Make your first payment</Link>} />
          ) : (
            <ul className="grid grid-cols-4 gap-3 sm:grid-cols-8">
              {people.map((c) => (
                <li key={c.userId}>
                  <Link to={`/app/people/${c.userId}`} className="flex flex-col items-center gap-1.5 rounded-xl p-1 text-center hover:bg-slate-50">
                    <Avatar name={c.name} id={c.userId} />
                    <span className="w-full truncate text-xs text-slate-700">{c.name.split(' ')[0]}</span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>
        {/* Financial health */}
        <Card title={t('dash.health')} subtitle={`${health.score}/100 · ${health.rating}`} action={<Link to="/app/planning" className="text-sm font-medium text-brand-600">Plan</Link>}>
          <ul className="space-y-2.5">
            {health.factors.map((f) => (
              <li key={f.name}>
                <div className="flex justify-between text-xs"><span className="text-slate-600">{f.name}</span><span className="tabular text-slate-500">{f.score}/{f.max}</span></div>
                <Progress value={(f.score / f.max) * 100} tone="bg-brand-500" />
              </li>
            ))}
          </ul>
        </Card>
      </div>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        <Card title={t('dash.recent')} className="lg:col-span-2" action={<Link to="/app/transactions" className="text-sm font-medium text-brand-600">{t('common.viewAll')}</Link>}>
          {txns.length === 0 ? <Empty icon="list" title="No transactions yet" /> : (
            <ul className="divide-y divide-slate-100">
              {txns.map((x) => (
                <li key={x.id}>
                  <Link to={`/app/transactions/${x.id}`} className="-mx-2 flex items-center gap-3 rounded-xl px-2 py-2.5 hover:bg-slate-50">
                    <Avatar name={x.direction === 'CREDIT' ? x.fromName : x.toName} id={x.direction === 'CREDIT' ? x.fromAccountNumber : x.toAccountNumber} size="sm" />
                    <div className="min-w-0 flex-1">
                      <p className="truncate text-sm font-medium text-slate-900">{x.direction === 'CREDIT' ? `From ${x.fromName}` : `To ${x.toName}`}</p>
                      <p className="truncate text-xs text-slate-500">{x.description} · {dateTime(x.createdAt)}</p>
                    </div>
                    <div className="flex shrink-0 flex-col items-end gap-1">
                      <Amount value={x.amount} direction={x.direction} />
                      {x.status !== 'COMPLETED' && <StatusBadge status={x.status} />}
                    </div>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>
        <Card title={t('dash.byCategory')} subtitle="Last 30 days">
          {summary.byCategory.length === 0 ? <Empty icon="pie">No spending yet.</Empty> : (
            <ul className="space-y-3">
              {summary.byCategory.slice(0, 6).map((c) => (
                <li key={c.category}>
                  <div className="flex justify-between text-sm"><span className="capitalize text-slate-700">{c.category.toLowerCase()}</span><span className="tabular text-slate-900">{moneyShort(c.amount)}</span></div>
                  <div className="mt-1"><Progress value={(Number(c.amount) / maxCategory) * 100} tone="bg-violet-500" /></div>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <Card title={t('dash.cashflow')} subtitle={`In ${moneyShort(summary.totalIn)} · Out ${moneyShort(summary.totalOut)} in 30 days`}>
        <div className="h-60">
          <ResponsiveContainer width="100%" height="100%">
            <BarChart data={chart} margin={{ left: 8, right: 8 }}>
              <CartesianGrid strokeDasharray="3 3" vertical={false} stroke="var(--color-slate-200)" />
              <XAxis dataKey="date" tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} interval="preserveStartEnd" minTickGap={20} />
              <YAxis tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} width={60} tickFormatter={(v) => `₹${v >= 1000 ? `${v / 1000}k` : v}`} />
              <Tooltip formatter={(v) => money(v)} contentStyle={{ background: 'var(--color-surface)', border: '1px solid var(--color-slate-200)', borderRadius: 12 }} />
              <Bar dataKey="In" fill="#10b981" radius={[4, 4, 0, 0]} />
              <Bar dataKey="Out" fill="#6366f1" radius={[4, 4, 0, 0]} />
            </BarChart>
          </ResponsiveContainer>
        </div>
      </Card>
    </div>
  );
}
