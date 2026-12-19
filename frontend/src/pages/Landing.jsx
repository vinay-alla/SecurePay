import { Link, Navigate } from 'react-router-dom';
import Icon from '../components/icons.jsx';
import { Logo, PreferenceControls } from '../components/Layout.jsx';
import PhoneMockup from '../components/PhoneMockup.jsx';
import { DemoBanner } from '../components/DemoBanner.jsx';
import { RadarShield, TerminalFeed } from '../components/Cyber.jsx';
import { useAuth } from '../context/AuthContext.jsx';

const ways = [
  ['qr', 'Scan any QR', 'Point your camera at a SecurePay QR and pay in two taps.', 'bg-indigo-100 text-indigo-700'],
  ['sparkles', 'Pay ID & mobile', 'Send to name@securepay or a mobile number. No account numbers to remember.', 'bg-violet-100 text-violet-700'],
  ['arrowDownLeft', 'Request money', 'Split bills and get paid back with a single request.', 'bg-amber-100 text-amber-800'],
  ['receipt', 'Bills & recharge', 'Electricity, water, mobile and more from verified billers.', 'bg-rose-100 text-rose-700'],
  ['card', 'Virtual cards', 'Shop online with cards you can freeze in one tap.', 'bg-sky-100 text-sky-700'],
  ['calendar', 'Autopay', 'Schedule rent and recurring payments. Each run is still fraud-checked.', 'bg-emerald-100 text-emerald-700'],
];

const shield = [
  ['shieldCheck', 'Every payment risk-scored', 'Rules, your own spending pattern and a machine-learning model score each payment 0-100 in milliseconds.'],
  ['alert', 'Scam warnings before you pay', 'Payees reported by other customers, first-time payees and suspicious money requests are flagged on screen.'],
  ['key', 'PIN for every payment', 'A separate payment PIN, one-time codes for unusual payments, and lockout after wrong attempts.'],
  ['eye', 'Human review', 'Risky payments are held for our fraud team instead of leaving your account.'],
];

const steps = [
  ['00–29', 'Approved', 'Looks like you. Paid instantly.', 'bg-emerald-500'],
  ['30–59', 'Verify', 'Something is new. We send a one-time code.', 'bg-amber-500'],
  ['60–79', 'Hold', 'Our fraud team checks it first.', 'bg-orange-500'],
  ['80–100', 'Blocked', 'Stopped before any money moves.', 'bg-rose-500'],
];

export default function Landing() {
  const { user, isAdmin } = useAuth();
  if (user) return <Navigate to={isAdmin ? '/admin' : '/app'} replace />;

  return (
    <div className="min-h-screen overflow-x-hidden bg-surface">
      <DemoBanner />
      {/* Hero */}
      <section className="relative overflow-hidden bg-gradient-to-b from-indigo-50 via-violet-50 to-surface">
        <div className="blob -left-24 -top-24 h-96 w-96 bg-indigo-300/40" />
        <div className="blob right-0 top-32 h-80 w-80 bg-fuchsia-300/30" />
        <header className="relative mx-auto flex max-w-6xl items-center justify-between px-4 py-5 md:px-8">
          <Logo />
          <div className="flex items-center gap-2 text-sm">
            <span className="hidden sm:block"><PreferenceControls /></span>
            <Link to="/login" className="rounded-full px-4 py-2 font-semibold text-slate-700 hover:bg-white/60">Sign in</Link>
            <Link to="/register" className="rounded-full bg-primary px-5 py-2 font-semibold text-primary-fg shadow-lg shadow-indigo-500/30 hover:bg-primary-hover">Get started</Link>
          </div>
        </header>
        <div className="relative mx-auto grid grid-cols-1 max-w-6xl items-center gap-12 px-4 pb-20 pt-6 md:px-8 lg:grid-cols-2 lg:pt-12">
          <div>
            <span className="inline-flex items-center gap-2 rounded-full bg-white px-3 py-1 text-xs font-semibold text-indigo-700 shadow-sm">
              <span className="h-1.5 w-1.5 rounded-full bg-emerald-500 animate-pulse-dot" /> Fraud Shield on every payment
            </span>
            <h1 className="mt-5 text-4xl font-extrabold leading-[1.08] tracking-tight text-slate-900 md:text-6xl">
              Pay anyone.<br />
              <span className="bg-gradient-to-r from-indigo-600 via-violet-600 to-fuchsia-600 bg-clip-text text-transparent">Never get scammed.</span>
            </h1>
            <p className="mt-5 max-w-xl text-lg text-slate-600">
              SecurePay is a payment app that checks every payment before it leaves your account, warns you about
              scammers, and explains every decision in plain words.
            </p>
            <div className="mt-8 flex flex-wrap gap-3">
              <Link to="/register" className="inline-flex items-center gap-2 rounded-full bg-primary px-6 py-3.5 font-semibold text-primary-fg shadow-xl shadow-indigo-500/30 hover:bg-primary-hover">
                Create free account <Icon name="chevronRight" className="h-5 w-5" />
              </Link>
              <Link to="/login" className="inline-flex items-center gap-2 rounded-full bg-white px-6 py-3.5 font-semibold text-slate-800 shadow hover:bg-slate-50">
                <Icon name="key" className="h-5 w-5" /> Sign in
              </Link>
            </div>
            <dl className="mt-10 grid max-w-md grid-cols-3 gap-4">
              {[['< 1 s', 'to send money'], ['0–100', 'risk score per payment'], ['24 × 7', 'fraud monitoring']].map(([v, l]) => (
                <div key={l}>
                  <dd className="text-2xl font-bold text-slate-900">{v}</dd>
                  <dt className="text-xs text-slate-500">{l}</dt>
                </div>
              ))}
            </dl>
          </div>
          <PhoneMockup className="lg:ml-auto" />
        </div>
      </section>

      {/* Ways to pay */}
      <section className="mx-auto max-w-6xl px-4 py-16 md:px-8">
        <p className="text-sm font-semibold uppercase tracking-wider text-indigo-600">Everything you pay for</p>
        <h2 className="mt-2 text-3xl font-bold tracking-tight text-slate-900">One app for every payment</h2>
        <div className="mt-8 grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {ways.map(([icon, title, text, tone]) => (
            <div key={title} className="rounded-3xl border border-slate-200 bg-surface p-6 transition hover:-translate-y-1 hover:shadow-xl hover:shadow-indigo-500/10">
              <span className={`flex h-12 w-12 items-center justify-center rounded-2xl ${tone}`}><Icon name={icon} className="h-6 w-6" /></span>
              <p className="mt-4 text-lg font-semibold text-slate-900">{title}</p>
              <p className="mt-1 text-sm text-slate-600">{text}</p>
            </div>
          ))}
        </div>
      </section>

      {/* Fraud Shield */}
      <section className="relative overflow-hidden bg-slate-900 py-16 text-white">
        <div className="blob -right-20 top-0 h-96 w-96 bg-indigo-600/40" />
        <div className="blob -left-20 bottom-0 h-80 w-80 bg-emerald-500/20" />
        <div className="relative mx-auto max-w-6xl px-4 md:px-8">
          <div className="flex items-center justify-between gap-8">
            <div>
              <p className="text-sm font-semibold uppercase tracking-wider text-emerald-300">SecurePay Fraud Shield</p>
              <h2 className="mt-2 max-w-2xl text-3xl font-bold tracking-tight">Security that works before the money moves, not after</h2>
            </div>
            <div className="hidden shrink-0 md:block"><RadarShield size={150} /></div>
          </div>
          <div className="mt-10 grid grid-cols-1 gap-6 md:grid-cols-2">
            {shield.map(([icon, title, text]) => (
              <div key={title} className="flex gap-4 rounded-3xl bg-white/5 p-6 ring-1 ring-white/10">
                <span className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-emerald-400/15 text-emerald-300"><Icon name={icon} className="h-6 w-6" /></span>
                <div>
                  <p className="text-lg font-semibold">{title}</p>
                  <p className="mt-1 text-sm text-slate-300">{text}</p>
                </div>
              </div>
            ))}
          </div>
          <div className="mt-10 grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
            {steps.map(([range, label, text, dot]) => (
              <div key={label} className="rounded-2xl bg-white/5 p-5 ring-1 ring-white/10">
                <div className="flex items-center gap-2">
                  <span className={`h-2.5 w-2.5 rounded-full ${dot}`} />
                  <span className="tabular text-sm font-semibold text-slate-300">{range}</span>
                </div>
                <p className="mt-2 text-lg font-bold">{label}</p>
                <p className="text-sm text-slate-400">{text}</p>
              </div>
            ))}
          </div>
          <TerminalFeed lines={6} className="mt-10" />
          <p className="mt-2 text-xs text-slate-400">Sample events for illustration, not real customer data.</p>
        </div>
      </section>

      {/* CTA */}
      <section className="mx-auto max-w-6xl px-4 py-16 md:px-8">
        <div className="brand-gradient relative overflow-hidden rounded-[2rem] px-8 py-12 text-center text-white">
          <div className="blob -left-10 -top-10 h-56 w-56 bg-white/20" />
          <h2 className="relative text-3xl font-bold">Start paying the safe way</h2>
          <p className="relative mt-2 text-indigo-100">Free to join. Virtual money only, so you can explore without risk.</p>
          <Link to="/register" className="relative mt-6 inline-flex items-center gap-2 rounded-full bg-white px-6 py-3 font-semibold text-indigo-700 shadow-lg hover:bg-indigo-50">
            Create your account <Icon name="chevronRight" className="h-5 w-5" />
          </Link>
        </div>
      </section>

      <footer className="border-t border-slate-200 py-6 text-center text-xs text-slate-500">
        SecurePay is a learning project. All money is virtual and no real payments are processed.
      </footer>
    </div>
  );
}
