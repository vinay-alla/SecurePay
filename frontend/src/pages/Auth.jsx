import { useState } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { Logo } from '../components/Layout.jsx';
import { Button, ErrorBanner, Field, Input, Notice } from '../components/ui.jsx';
import { useAuth } from '../context/AuthContext.jsx';

function Shell({ title, children, footer }) {
  return (
    <div className="flex min-h-screen items-center justify-center bg-slate-50 px-4 py-10">
      <div className="w-full max-w-sm">
        <Link to="/" className="mb-6 flex justify-center"><Logo /></Link>
        <div className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
          <h1 className="mb-5 text-xl font-semibold text-slate-900">{title}</h1>
          {children}
        </div>
        <p className="mt-4 text-center text-sm text-slate-600">{footer}</p>
      </div>
    </div>
  );
}

export function Login() {
  const { user, isAdmin, login } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const [form, setForm] = useState({ email: '', password: '' });
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  if (user) return <Navigate to={isAdmin ? '/admin' : '/app'} replace />;

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await login(form.email, form.password);
      navigate(res.user.role === 'ADMIN' ? '/admin' : '/app');
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Shell title="Sign in" footer={<>New here? <Link className="font-medium text-brand-700" to="/register">Open an account</Link></>}>
      {params.get('expired') && <div className="mb-4"><Notice tone="warning">Your session expired. Please sign in again.</Notice></div>}
      <ErrorBanner error={error} />
      <form onSubmit={submit} className="space-y-4">
        <Field label="Email">
          <Input type="email" autoComplete="email" required value={form.email}
                 onChange={(e) => setForm({ ...form, email: e.target.value })} />
        </Field>
        <Field label="Password">
          <Input type="password" autoComplete="current-password" required value={form.password}
                 onChange={(e) => setForm({ ...form, password: e.target.value })} />
        </Field>
        <Button type="submit" className="w-full" disabled={busy}>{busy ? 'Signing in...' : 'Sign in'}</Button>
      </form>
      <p className="mt-4 text-xs text-slate-500">
        Seeded demo logins are configured in <code>backend/src/main/resources/application.yml</code> (see <code>.env.example</code>).
      </p>
    </Shell>
  );
}

const rules = [
  [/.{8,}/, 'At least 8 characters'],
  [/[A-Z]/, 'An uppercase letter'],
  [/[a-z]/, 'A lowercase letter'],
  [/\d/, 'A number'],
  [/[^A-Za-z0-9]/, 'A symbol'],
];

export function Register() {
  const { user, register } = useAuth();
  const navigate = useNavigate();
  const [form, setForm] = useState({ fullName: '', email: '', password: '' });
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  if (user) return <Navigate to="/app" replace />;
  const strongEnough = rules.every(([re]) => re.test(form.password));

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await register(form.fullName, form.email, form.password);
      navigate('/app');
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Shell title="Open a SecurePay account" footer={<>Already registered? <Link className="font-medium text-brand-700" to="/login">Sign in</Link></>}>
      <ErrorBanner error={error} />
      <form onSubmit={submit} className="space-y-4">
        <Field label="Full name" error={error?.fieldErrors?.fullName}>
          <Input required autoComplete="name" value={form.fullName}
                 onChange={(e) => setForm({ ...form, fullName: e.target.value })} />
        </Field>
        <Field label="Email" error={error?.fieldErrors?.email}>
          <Input type="email" required autoComplete="email" value={form.email}
                 onChange={(e) => setForm({ ...form, email: e.target.value })} />
        </Field>
        <Field label="Password" error={error?.fieldErrors?.password}>
          <Input type="password" required autoComplete="new-password" value={form.password}
                 onChange={(e) => setForm({ ...form, password: e.target.value })} />
        </Field>
        <ul className="grid grid-cols-2 gap-1 text-xs">
          {rules.map(([re, label]) => (
            <li key={label} className={re.test(form.password) ? 'text-emerald-700' : 'text-slate-400'}>
              {re.test(form.password) ? '✓' : '•'} {label}
            </li>
          ))}
        </ul>
        <Button type="submit" className="w-full" disabled={busy || !strongEnough}>
          {busy ? 'Creating...' : 'Create account'}
        </Button>
        <p className="text-xs text-slate-500">A savings account with a zero balance is opened for you. Add virtual funds from Accounts.</p>
      </form>
    </Shell>
  );
}
