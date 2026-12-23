import { useState } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import Icon from '../components/icons.jsx';
import PhoneMockup from '../components/PhoneMockup.jsx';
import { Logo, PreferenceControls } from '../components/Layout.jsx';
import { DemoBanner, DemoLogins, ShownCode, usePublicConfig } from '../components/DemoBanner.jsx';
import { Button, ErrorBanner, Field, Input, Notice } from '../components/ui.jsx';
import { useAuth } from '../context/AuthContext.jsx';
import { useFeedback } from '../context/Feedback.jsx';
import { api } from '../services/api.js';
import { passkeysSupported, signInWithPasskey } from '../services/passkeys.js';

function Shell({ title, subtitle, children, footer }) {
  return (
    <div className="flex min-h-screen bg-slate-50">
      <div className="brand-gradient relative hidden w-[46%] flex-col justify-between overflow-hidden p-10 text-white lg:flex">
        <div className="blob -right-24 -top-24 h-96 w-96 bg-fuchsia-400/40" />
        <div className="blob -bottom-32 -left-16 h-96 w-96 bg-indigo-300/30" />
        <Link to="/" className="relative"><Logo light /></Link>
        <div className="relative">
          <p className="text-3xl font-bold leading-tight">Pay anyone.<br />Never get scammed.</p>
          <p className="mt-3 max-w-sm text-indigo-100">Every payment is checked by Fraud Shield before it leaves your account.</p>
          <PhoneMockup className="mt-8 scale-90" />
        </div>
        <p className="relative text-xs text-indigo-100/80">Simulation only · all money is virtual</p>
      </div>
      <div className="flex flex-1 flex-col">
        <DemoBanner />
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

function CodeInput({ value, onChange, autoFocus = true, allowRecovery = false }) {
  // With an authenticator app, a recovery code (abcde-fghij) is accepted too.
  const clean = (v) => (allowRecovery ? v.replace(/[^A-Za-z0-9-]/g, '').slice(0, 11) : v.replace(/\D/g, ''));
  return (
    <Input inputMode={allowRecovery ? 'text' : 'numeric'} autoComplete="one-time-code" maxLength={allowRecovery ? 11 : 6}
           required autoFocus={autoFocus} value={value} onChange={(e) => onChange(clean(e.target.value))}
           className="w-full rounded-lg border border-slate-300 bg-surface px-3 py-2 text-center font-mono text-xl tracking-[0.5em] text-slate-900 outline-none focus:border-brand-600 focus:ring-2 focus:ring-brand-100" />
  );
}

export function Login() {
  const { user, isAdmin, login, verifyLogin, finish } = useAuth();
  const publicConfig = usePublicConfig();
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

  const withPasskey = async () => {
    setError(null);
    try {
      const res = await signInWithPasskey();
      if (res) go(finish(res));
    } catch (err) {
      setError(err);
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
    const app = challenge.twoFactorMethod === 'TOTP';
    const ready = /^\d{6}$/.test(code) || (app && /^[A-Za-z0-9]{5}-?[A-Za-z0-9]{5}$/.test(code));
    return (
      <Shell title="Two-step verification"
             subtitle={app ? 'Open your authenticator app and enter the 6-digit code for SecurePay. Lost your phone? Use a recovery code.'
               : challenge.demoCode ? 'Enter the 6-digit sign-in code.' : 'We emailed you a 6-digit code. It is valid for 5 minutes.'}
             footer={<button className="font-medium text-brand-700" onClick={() => { setChallenge(null); setCode(''); setError(null); }}>Use a different account</button>}>
        {challenge.demoCode && <div className="mb-4"><ShownCode code={challenge.demoCode} what="sign-in code" /></div>}
        <ErrorBanner error={error} />
        <form onSubmit={verify} className="space-y-4">
          <Field label={app ? 'Authenticator or recovery code' : 'Verification code'}>
            <CodeInput value={code} onChange={setCode} allowRecovery={app} />
          </Field>
          <Button type="submit" className="w-full" busy={busy} disabled={!ready}>Verify and sign in</Button>
        </form>
      </Shell>
    );
  }

  return (
    <Shell title="Welcome back" subtitle="Sign in to your SecurePay account."
           footer={<>New here? <Link className="font-medium text-brand-700" to="/register">Open an account</Link></>}>
      {params.get('expired') && <div className="mb-4"><Notice tone="warning">Your session ended. Please sign in again.</Notice></div>}
      {params.get('reset') && <div className="mb-4"><Notice tone="success">Password reset. Sign in with your new password.</Notice></div>}
      <DemoLogins onPick={(l) => setForm({ email: l.email, password: l.password })} />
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
      {passkeysSupported() && <Button variant="secondary" icon="key" className="mt-3 w-full" onClick={withPasskey}>Sign in with a passkey</Button>}
      {!publicConfig?.publicDemo && <p className="mt-4 text-xs text-slate-500">
        Demo logins are seeded from <code>backend/src/main/resources/application.yml</code> (see <code>.env.example</code>).
      </p>}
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
          <ShownCode code={challenge.demoCode} what="reset code" />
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
