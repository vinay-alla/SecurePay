import { useState } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import Icon from '../components/icons.jsx';
import { Logo, PreferenceControls } from '../components/Layout.jsx';
import { Button, ErrorBanner, Field, Input, Notice } from '../components/ui.jsx';
import { useAuth } from '../context/AuthContext.jsx';
import { useFeedback } from '../context/Feedback.jsx';
import { api } from '../services/api.js';

function Shell({ title, subtitle, children, footer }) {
  return (
    <div className="flex min-h-screen bg-slate-50">
      <div className="relative hidden w-[44%] flex-col justify-between overflow-hidden bg-gradient-to-br from-[#0f766e] via-[#115e59] to-[#0f172a] p-10 text-white lg:flex">
        <div className="absolute -right-24 -top-24 h-80 w-80 rounded-full bg-white/10 blur-2xl" />
        <div className="absolute -bottom-32 -left-10 h-96 w-96 rounded-full bg-teal-300/10 blur-3xl" />
        <Link to="/" className="relative inline-flex items-center gap-2 text-lg font-semibold">
          <Icon name="shieldCheck" className="h-7 w-7" /> SecurePay
        </Link>
        <div className="relative">
          <p className="text-3xl font-semibold leading-tight">Every payment checked.<br />Every decision explained.</p>
          <ul className="mt-6 space-y-3 text-sm text-teal-50">
            {['Hybrid fraud engine: rules, behaviour and machine learning', 'One-time codes only when something looks unusual',
              'Double-entry ledger: no lost or duplicated rupees'].map((x) => (
              <li key={x} className="flex items-center gap-2"><Icon name="check" className="h-4 w-4 text-teal-300" />{x}</li>
            ))}
          </ul>
        </div>
        <p className="relative text-xs text-teal-100/80">Simulation only. All money is virtual.</p>
      </div>
      <div className="flex flex-1 flex-col">
        <div className="flex items-center justify-between p-4">
          <Link to="/" className="lg:invisible"><Logo /></Link>
          <PreferenceControls />
        </div>
        <div className="flex flex-1 items-center justify-center px-4 pb-10">
          <div className="w-full max-w-sm animate-slide">
            <h1 className="text-2xl font-semibold tracking-tight text-slate-900">{title}</h1>
            {subtitle && <p className="mt-1 text-sm text-slate-500">{subtitle}</p>}
            <div className="mt-6">{children}</div>
            <p className="mt-6 text-center text-sm text-slate-600">{footer}</p>
          </div>
        </div>
      </div>
    </div>
  );
}

function CodeInput({ value, onChange, autoFocus = true }) {
  return (
    <Input inputMode="numeric" autoComplete="one-time-code" pattern="\d{6}" maxLength={6} required autoFocus={autoFocus}
           value={value} onChange={(e) => onChange(e.target.value.replace(/\D/g, ''))}
           className="w-full rounded-lg border border-slate-300 bg-surface px-3 py-2 text-center font-mono text-xl tracking-[0.5em] text-slate-900 outline-none focus:border-brand-600 focus:ring-2 focus:ring-brand-100" />
  );
}

export function Login() {
  const { user, isAdmin, login, verifyLogin } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const [form, setForm] = useState({ email: '', password: '' });
  const [challenge, setChallenge] = useState(null);
  const [code, setCode] = useState('');
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  if (user) return <Navigate to={isAdmin ? '/admin' : '/app'} replace />;

  const go = (res) => navigate(res.user.role === 'ADMIN' ? '/admin' : '/app');

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await login(form.email, form.password);
      if (res.twoFactorRequired) setChallenge(res);
      else go(res);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const verify = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      go(await verifyLogin(challenge.challenge, code));
    } catch (err) {
      setError(err);
      setCode('');
    } finally {
      setBusy(false);
    }
  };

  if (challenge) {
    return (
      <Shell title="Two-step verification" subtitle="Enter the 6-digit code we sent to your registered email and phone."
             footer={<button className="font-medium text-brand-700" onClick={() => { setChallenge(null); setCode(''); setError(null); }}>Use a different account</button>}>
        {challenge.demoCode && (
          <div className="mb-4"><Notice tone="info" icon="phone">Simulated SMS: your code is <b className="tabular tracking-widest">{challenge.demoCode}</b></Notice></div>
        )}
        <ErrorBanner error={error} />
        <form onSubmit={verify} className="space-y-4">
          <Field label="Verification code"><CodeInput value={code} onChange={setCode} /></Field>
          <Button type="submit" className="w-full" busy={busy} disabled={code.length !== 6}>Verify and sign in</Button>
        </form>
      </Shell>
    );
  }

  return (
    <Shell title="Welcome back" subtitle="Sign in to your SecurePay account."
           footer={<>New here? <Link className="font-medium text-brand-700" to="/register">Open an account</Link></>}>
      {params.get('expired') && <div className="mb-4"><Notice tone="warning">Your session ended. Please sign in again.</Notice></div>}
      {params.get('reset') && <div className="mb-4"><Notice tone="success">Password reset. Sign in with your new password.</Notice></div>}
      <ErrorBanner error={error} />
      <form onSubmit={submit} className="space-y-4">
        <Field label="Email">
          <Input type="email" autoComplete="email" required value={form.email} onChange={(e) => setForm({ ...form, email: e.target.value })} />
        </Field>
        <Field label={<span className="flex justify-between">Password <Link to="/forgot-password" className="font-normal text-brand-700">Forgot password?</Link></span>}>
          <Input type="password" autoComplete="current-password" required value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} />
        </Field>
        <Button type="submit" className="w-full" busy={busy}>Sign in</Button>
      </form>
      <p className="mt-4 text-xs text-slate-500">
        Demo logins are seeded from <code>backend/src/main/resources/application.yml</code> (see <code>.env.example</code>).
      </p>
    </Shell>
  );
}

const passwordRules = [
  [/.{8,}/, 'At least 8 characters'],
  [/[A-Z]/, 'An uppercase letter'],
  [/[a-z]/, 'A lowercase letter'],
  [/\d/, 'A number'],
  [/[^A-Za-z0-9]/, 'A symbol'],
];

function PasswordChecklist({ password }) {
  return (
    <ul className="grid grid-cols-2 gap-1 text-xs">
      {passwordRules.map(([re, label]) => (
        <li key={label} className={`flex items-center gap-1 ${re.test(password) ? 'text-emerald-700' : 'text-slate-400'}`}>
          <Icon name={re.test(password) ? 'check' : 'info'} className="h-3 w-3" /> {label}
        </li>
      ))}
    </ul>
  );
}

const strong = (p) => passwordRules.every(([re]) => re.test(p));

export function Register() {
  const { user, register } = useAuth();
  const { toast } = useFeedback();
  const navigate = useNavigate();
  const [form, setForm] = useState({ fullName: '', email: '', password: '' });
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  if (user) return <Navigate to="/app" replace />;

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await register(form.fullName, form.email, form.password);
      toast('Account created. A savings account is ready for you.');
      navigate('/app');
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Shell title="Open a SecurePay account" subtitle="Takes under a minute. Everything here is virtual money."
           footer={<>Already registered? <Link className="font-medium text-brand-700" to="/login">Sign in</Link></>}>
      <ErrorBanner error={error} />
      <form onSubmit={submit} className="space-y-4">
        <Field label="Full name" error={error?.fieldErrors?.fullName}>
          <Input required autoComplete="name" value={form.fullName} onChange={(e) => setForm({ ...form, fullName: e.target.value })} />
        </Field>
        <Field label="Email" error={error?.fieldErrors?.email}>
          <Input type="email" required autoComplete="email" value={form.email} onChange={(e) => setForm({ ...form, email: e.target.value })} />
        </Field>
        <Field label="Password" error={error?.fieldErrors?.password}>
          <Input type="password" required autoComplete="new-password" value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} />
        </Field>
        <PasswordChecklist password={form.password} />
        <Button type="submit" className="w-full" busy={busy} disabled={!strong(form.password)}>Create account</Button>
      </form>
    </Shell>
  );
}

export function ForgotPassword() {
  const navigate = useNavigate();
  const [email, setEmail] = useState('');
  const [challenge, setChallenge] = useState(null);
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  const request = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      setChallenge(await api('/auth/forgot-password', { method: 'POST', body: { email } }));
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const reset = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api('/auth/reset-password', { method: 'POST', body: { challenge: challenge.challenge, code, newPassword: password } });
      navigate('/login?reset=1');
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Shell title="Reset your password" subtitle={challenge ? challenge.message : 'We will send a 6-digit code to your email.'}
           footer={<Link className="font-medium text-brand-700" to="/login">Back to sign in</Link>}>
      <ErrorBanner error={error} />
      {!challenge ? (
        <form onSubmit={request} className="space-y-4">
          <Field label="Email"><Input type="email" required autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
          <Button type="submit" className="w-full" busy={busy}>Send code</Button>
        </form>
      ) : (
        <form onSubmit={reset} className="space-y-4">
          {challenge.demoCode && <Notice tone="info" icon="mail">Simulated email: your code is <b className="tabular tracking-widest">{challenge.demoCode}</b></Notice>}
          <Field label="6-digit code"><CodeInput value={code} onChange={setCode} /></Field>
          <Field label="New password" error={error?.fieldErrors?.newPassword}>
            <Input type="password" required autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} />
          </Field>
          <PasswordChecklist password={password} />
          <Button type="submit" className="w-full" busy={busy} disabled={code.length !== 6 || !strong(password)}>Reset password</Button>
          <p className="text-xs text-slate-500">Resetting signs you out on every device.</p>
        </form>
      )}
    </Shell>
  );
}
