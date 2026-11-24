import { Link, Navigate } from 'react-router-dom';
import { Logo } from '../components/Layout.jsx';
import { useAuth } from '../context/AuthContext.jsx';

const pipeline = [
  ['Validate', 'Signed-in user, account ownership, amount format'],
  ['Mandatory checks', 'Frozen account, balance, per-transaction and daily limits'],
  ['Rules', 'New device, new recipient, odd hours, recent failures, password change'],
  ['Behaviour', 'Compared with your own recent spending and velocity'],
  ['ML model', 'Optional fraud probability from the Python service'],
  ['Decision', 'Approve, ask for an OTP, hold for review, or decline'],
];

const features = [
  ['Explainable risk scores', 'Every transfer gets a 0-100 score with the exact reasons that added points, never a black box.'],
  ['Reliable money movement', 'Double-entry ledger, row locking and idempotency keys: no lost or duplicated rupees.'],
  ['Fraud operations', 'Analysts review held payments, tune rules, freeze accounts and read a tamper-resistant audit log.'],
];

export default function Landing() {
  const { user, isAdmin } = useAuth();
  if (user) return <Navigate to={isAdmin ? '/admin' : '/app'} replace />;

  return (
    <div className="min-h-screen bg-surface">
      <header className="mx-auto flex max-w-6xl items-center justify-between px-4 py-5 md:px-8">
        <Logo />
        <div className="flex gap-2 text-sm">
          <Link to="/login" className="rounded-lg px-4 py-2 font-medium text-slate-700 hover:bg-slate-100">Sign in</Link>
          <Link to="/register" className="rounded-lg bg-brand-700 px-4 py-2 font-medium text-white hover:bg-brand-800">Open account</Link>
        </div>
      </header>

      <section className="mx-auto max-w-6xl px-4 pb-16 pt-10 md:px-8 md:pt-16">
        <p className="text-sm font-semibold uppercase tracking-wide text-brand-700">Banking simulation &middot; virtual money only</p>
        <h1 className="mt-3 max-w-3xl text-4xl font-semibold tracking-tight text-slate-900 md:text-5xl">
          Smarter transactions. Safer banking.
        </h1>
        <p className="mt-4 max-w-2xl text-lg text-slate-600">
          SecurePay checks every payment with rules, your own spending behaviour and machine learning, then tells you
          exactly why it approved, challenged or stopped it.
        </p>
        <div className="mt-8 flex flex-wrap gap-3">
          <Link to="/register" className="rounded-lg bg-brand-700 px-5 py-3 font-medium text-white hover:bg-brand-800">Create a demo account</Link>
          <Link to="/login" className="rounded-lg border border-slate-300 px-5 py-3 font-medium text-slate-700 hover:bg-slate-50">Sign in</Link>
        </div>
      </section>

      <section className="border-y border-slate-200 bg-slate-50">
        <div className="mx-auto grid max-w-6xl gap-6 px-4 py-12 md:grid-cols-3 md:px-8">
          {features.map(([title, text]) => (
            <div key={title}>
              <h2 className="font-semibold text-slate-900">{title}</h2>
              <p className="mt-2 text-sm text-slate-600">{text}</p>
            </div>
          ))}
        </div>
      </section>

      <section className="mx-auto max-w-6xl px-4 py-14 md:px-8">
        <h2 className="text-xl font-semibold text-slate-900">What happens when you press Send</h2>
        <ol className="mt-6 grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {pipeline.map(([step, text], i) => (
            <li key={step} className="rounded-xl border border-slate-200 p-4">
              <span className="text-xs font-semibold text-brand-700">STEP {i + 1}</span>
              <p className="mt-1 font-medium text-slate-900">{step}</p>
              <p className="mt-1 text-sm text-slate-600">{text}</p>
            </li>
          ))}
        </ol>
        <div className="mt-8 grid gap-3 text-sm sm:grid-cols-4">
          {[['0-29', 'Low', 'Approved', 'bg-emerald-50 text-emerald-800'],
            ['30-59', 'Medium', 'OTP check', 'bg-amber-50 text-amber-800'],
            ['60-79', 'High', 'Held for review', 'bg-orange-50 text-orange-800'],
            ['80-100', 'Critical', 'Declined', 'bg-rose-50 text-rose-800']].map(([range, level, action, cls]) => (
            <div key={level} className={`rounded-lg p-3 ${cls}`}>
              <p className="tabular font-semibold">{range}</p>
              <p>{level} &rarr; {action}</p>
            </div>
          ))}
        </div>
      </section>

      <footer className="border-t border-slate-200 py-6 text-center text-xs text-slate-500">
        SecurePay is a learning project. It does not process real money.
      </footer>
    </div>
  );
}
