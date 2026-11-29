import { Link, Navigate } from 'react-router-dom';
import { RadarShield, TerminalFeed } from '../components/Cyber.jsx';
import Icon from '../components/icons.jsx';
import { Logo, PreferenceControls } from '../components/Layout.jsx';
import { useAuth } from '../context/AuthContext.jsx';

const layers = [
  ['L0', 'Mandatory checks', 'Frozen account, balance, per-transaction, daily and monthly limits. Nothing overrides these.', 'lock'],
  ['L1', 'Rule engine', '12 tunable rules: new device, new recipient, odd hours, velocity, round-tripping, takeover signals.', 'sliders'],
  ['L2', 'Behaviour', 'Every payment is compared with your own spending history and timing.', 'activity'],
  ['L3', 'Machine learning', 'A Random Forest model adds a fraud probability. If it goes offline, the bank keeps working.', 'cpu'],
];

const threatLevels = [
  ['00–29', 'LOW', 'Approved instantly', 'border-emerald-400/40 text-emerald-300', 'bg-emerald-400'],
  ['30–59', 'ELEVATED', 'One-time code required', 'border-amber-400/40 text-amber-300', 'bg-amber-400'],
  ['60–79', 'HIGH', 'Held for an analyst', 'border-orange-400/40 text-orange-300', 'bg-orange-400'],
  ['80–100', 'CRITICAL', 'Blocked and alerted', 'border-rose-400/40 text-rose-300', 'bg-rose-400'],
];

const capabilities = [
  ['shieldCheck', 'Explainable risk scores', 'Every decision lists the exact signals that added points. No black box.'],
  ['key', 'Two-step sign-in', 'One-time codes, device trust, lockout after repeated failures, sign out everywhere.'],
  ['network', 'Fraud network graph', 'Follow the money across accounts to spot mules and round-tripping.'],
  ['flag', 'Case management', 'Held and disputed payments become cases that analysts assign, investigate and resolve.'],
  ['scroll', 'Tamper-proof audit trail', 'Append-only log of every security and money event. Never stores secrets.'],
  ['refresh', 'Ledger integrity', 'Double-entry bookkeeping with idempotency keys: no lost or duplicated rupees.'],
];

export default function Landing() {
  const { user, isAdmin } = useAuth();
  if (user) return <Navigate to={isAdmin ? '/admin' : '/app'} replace />;

  return (
    // The public page is always rendered as a dark console, whatever the app theme.
    <div className="dark min-h-screen bg-[#040b14] text-slate-800">
      <div className="grid-overlay pointer-events-none fixed inset-0 opacity-60" aria-hidden="true" />
      <div className="pointer-events-none fixed inset-x-0 top-0 h-[520px] bg-[radial-gradient(ellipse_at_top,rgb(34_211_238/0.18),transparent_65%)]" aria-hidden="true" />

      <header className="relative mx-auto flex max-w-6xl items-center justify-between px-4 py-5 md:px-8">
        <Logo />
        <div className="flex items-center gap-2 text-sm">
          <span className="hidden sm:block"><PreferenceControls /></span>
          <Link to="/login" className="rounded-lg px-4 py-2 font-medium text-cyan-100 hover:text-white">Sign in</Link>
          <Link to="/register" className="rounded-lg bg-primary px-4 py-2 font-semibold text-primary-fg hover:bg-primary-hover">Open account</Link>
        </div>
      </header>

      <section className="relative mx-auto grid max-w-6xl items-center gap-12 px-4 pb-16 pt-8 md:px-8 lg:grid-cols-2 lg:pt-16">
        <div>
          <p className="inline-flex items-center gap-2 rounded-full border border-cyan-400/30 bg-cyan-400/10 px-3 py-1 font-mono text-[11px] uppercase tracking-[0.2em] text-cyan-300">
            <span className="h-1.5 w-1.5 rounded-full bg-emerald-400 animate-pulse-dot" /> Threat engine online
          </p>
          <h1 className="mt-5 text-4xl font-semibold leading-[1.1] tracking-tight text-white md:text-6xl">
            Zero-trust banking.<br />
            <span className="bg-gradient-to-r from-cyan-300 to-emerald-300 bg-clip-text text-transparent">Every rupee threat-scanned.</span>
          </h1>
          <p className="mt-5 max-w-xl text-lg text-slate-600">
            SecurePay runs every payment through a four-layer defence of hard limits, rules, behaviour analysis and
            machine learning, then shows you exactly why it approved, challenged or blocked it.
          </p>
          <div className="mt-8 flex flex-wrap gap-3">
            <Link to="/register" className="inline-flex items-center gap-2 rounded-lg bg-primary px-5 py-3 font-semibold text-primary-fg shadow-[0_0_30px_-6px_rgb(34_211_238/0.8)] hover:bg-primary-hover">
              <Icon name="shieldCheck" className="h-5 w-5" /> Create a secure account
            </Link>
            <Link to="/login" className="inline-flex items-center gap-2 rounded-lg border border-cyan-400/30 px-5 py-3 font-medium text-cyan-100 hover:bg-cyan-400/10">
              <Icon name="key" className="h-5 w-5" /> Sign in
            </Link>
          </div>
          <dl className="mt-10 grid max-w-md grid-cols-3 gap-4 font-mono">
            {[['4', 'defence layers'], ['12', 'fraud rules'], ['0', 'secrets logged']].map(([v, l]) => (
              <div key={l}>
                <dt className="text-[10px] uppercase tracking-widest text-slate-500">{l}</dt>
                <dd className="text-2xl font-semibold text-cyan-300 neon-text">{v}</dd>
              </div>
            ))}
          </dl>
        </div>
        <div className="relative flex flex-col items-center">
          <RadarShield size={280} />
          <TerminalFeed lines={6} className="-mt-10 w-full max-w-lg" />
        </div>
      </section>

      <section className="relative border-y border-cyan-400/10 bg-[#061120]/80">
        <div className="mx-auto max-w-6xl px-4 py-14 md:px-8">
          <p className="font-mono text-xs uppercase tracking-[0.25em] text-cyan-300">// defence in depth</p>
          <h2 className="mt-2 text-2xl font-semibold text-white">What happens in the 300 ms after you press Send</h2>
          <ol className="mt-8 grid gap-4 md:grid-cols-4">
            {layers.map(([id, title, text, icon], i) => (
              <li key={id} className="hud relative rounded-xl border border-cyan-400/15 bg-[#071426] p-5">
                <div className="flex items-center justify-between">
                  <span className="flex h-10 w-10 items-center justify-center rounded-lg bg-cyan-400/10 text-cyan-300"><Icon name={icon} /></span>
                  <span className="font-mono text-xs text-cyan-400/70">{id}</span>
                </div>
                <p className="mt-4 font-semibold text-white">{title}</p>
                <p className="mt-1 text-sm text-slate-600">{text}</p>
                {i < layers.length - 1 && <Icon name="chevronRight" className="absolute -right-4 top-1/2 hidden h-5 w-5 -translate-y-1/2 text-cyan-400/50 md:block" />}
              </li>
            ))}
          </ol>
        </div>
      </section>

      <section className="relative mx-auto max-w-6xl px-4 py-14 md:px-8">
        <p className="font-mono text-xs uppercase tracking-[0.25em] text-cyan-300">// threat levels</p>
        <h2 className="mt-2 text-2xl font-semibold text-white">A proportionate response to every risk score</h2>
        <div className="mt-8 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {threatLevels.map(([range, level, action, cls, dot]) => (
            <div key={level} className={`rounded-xl border bg-[#071426] p-5 ${cls}`}>
              <div className="flex items-center justify-between">
                <span className="font-mono text-2xl font-semibold">{range}</span>
                <span className={`h-2.5 w-2.5 rounded-full ${dot} shadow-[0_0_12px_currentColor]`} />
              </div>
              <p className="mt-3 font-mono text-xs tracking-widest">{level}</p>
              <p className="mt-1 text-sm text-slate-700">{action}</p>
            </div>
          ))}
        </div>
      </section>

      <section className="relative mx-auto max-w-6xl px-4 pb-16 md:px-8">
        <p className="font-mono text-xs uppercase tracking-[0.25em] text-cyan-300">// security operations</p>
        <h2 className="mt-2 text-2xl font-semibold text-white">Built like a real fraud operations centre</h2>
        <div className="mt-8 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {capabilities.map(([icon, title, text]) => (
            <div key={title} className="group rounded-xl border border-cyan-400/10 bg-[#071426]/80 p-5 transition hover:border-cyan-400/40 hover:shadow-[0_0_30px_-12px_rgb(34_211_238/0.6)]">
              <Icon name={icon} className="h-6 w-6 text-cyan-300" />
              <p className="mt-3 font-semibold text-white">{title}</p>
              <p className="mt-1 text-sm text-slate-600">{text}</p>
            </div>
          ))}
        </div>
      </section>

      <footer className="relative border-t border-cyan-400/10 py-6 text-center font-mono text-[11px] text-slate-500">
        SecurePay · learning project · simulated money only · no real transactions are processed
      </footer>
    </div>
  );
}
