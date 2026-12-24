import QRCode from 'qrcode';
import { useEffect, useState } from 'react';
import { useAuth } from '../context/AuthContext.jsx';
import { useFeedback } from '../context/Feedback.jsx';
import { api } from '../services/api.js';
import { Button, Card, ErrorBanner, Field, Input } from './ui.jsx';

/** Authenticator-app (TOTP) sign-in: scan a QR code, confirm with a code, keep the recovery codes. */
export default function AuthenticatorCard() {
  const { user, updateUser } = useAuth();
  const { toast } = useFeedback();
  const [status, setStatus] = useState(null);
  const [setup, setSetup] = useState(null);
  const [qr, setQr] = useState('');
  const [code, setCode] = useState('');
  const [recovery, setRecovery] = useState(null);
  const [off, setOff] = useState({ password: '', code: '' });
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => { api('/auth/totp').then(setStatus).catch(setError); }, []);
  useEffect(() => {
    if (!setup) return;
    QRCode.toString(setup.otpauthUri, { type: 'svg', margin: 1, errorCorrectionLevel: 'M', color: { dark: '#0f172a', light: '#ffffff' } })
      .then(setQr).catch(() => setQr(''));
  }, [setup]);

  const run = async (fn) => {
    setBusy(true);
    setError(null);
    try {
      await fn();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const start = () => run(async () => setSetup(await api('/auth/totp/setup', { method: 'POST' })));

  const enable = (e) => {
    e.preventDefault();
    run(async () => {
      const res = await api('/auth/totp/enable', { method: 'POST', body: { code } });
      setRecovery(res.recoveryCodes);
      setSetup(null);
      setCode('');
      setStatus({ enabled: true, recoveryCodesLeft: res.recoveryCodes.length });
      updateUser({ ...user, totpEnabled: true });
      toast('Authenticator sign-in is on');
    });
  };

  const disable = (e) => {
    e.preventDefault();
    run(async () => {
      await api('/auth/totp/disable', { method: 'POST', body: off });
      setOff({ password: '', code: '' });
      setRecovery(null);
      setStatus({ enabled: false, recoveryCodesLeft: 0 });
      updateUser({ ...user, totpEnabled: false });
      toast('Authenticator sign-in is off', 'info');
    });
  };

  const download = () => {
    const blob = new Blob([`SecurePay recovery codes (each works once)\n\n${recovery.join('\n')}\n`], { type: 'text/plain' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = 'securepay-recovery-codes.txt';
    a.click();
    URL.revokeObjectURL(a.href);
  };

  return (
    <Card title="Authenticator app" subtitle="Sign in with a code from Google Authenticator, Microsoft Authenticator, 1Password or similar.">
      <ErrorBanner error={error} />
      {!status ? null : recovery ? (
        <div className="space-y-3">
          <p className="text-sm text-slate-700">Save these recovery codes somewhere safe. Each one signs you in once if you lose your phone. They won&apos;t be shown again.</p>
          <ul className="grid grid-cols-2 gap-2 rounded-lg bg-slate-50 p-3 font-mono text-sm text-slate-900">
            {recovery.map((c) => <li key={c}>{c}</li>)}
          </ul>
          <div className="flex gap-2">
            <Button variant="secondary" icon="download" onClick={download}>Download</Button>
            <Button onClick={() => setRecovery(null)}>I saved them</Button>
          </div>
        </div>
      ) : status.enabled ? (
        <form onSubmit={disable} className="space-y-3">
          <p className="text-sm text-emerald-700">On. {status.recoveryCodesLeft} recovery code(s) left.</p>
          <p className="text-xs text-slate-500">Turning it off needs your password and a current code (or a recovery code).</p>
          <Field label="Password"><Input type="password" autoComplete="current-password" required value={off.password} onChange={(e) => setOff({ ...off, password: e.target.value })} /></Field>
          <Field label="Authenticator or recovery code"><Input required maxLength={11} value={off.code} onChange={(e) => setOff({ ...off, code: e.target.value.trim() })} /></Field>
          <Button type="submit" variant="secondary" busy={busy}>Turn off</Button>
        </form>
      ) : setup ? (
        <form onSubmit={enable} className="space-y-3">
          <p className="text-sm text-slate-700">1. Scan this QR code with your authenticator app.</p>
          {qr && <div className="mx-auto w-44 rounded-lg bg-white p-2" aria-label="QR code for your authenticator app" dangerouslySetInnerHTML={{ __html: qr }} />}
          <p className="text-xs text-slate-500">Can&apos;t scan? Enter this key: <code className="break-all font-mono text-slate-800">{setup.secret}</code></p>
          <p className="text-sm text-slate-700">2. Enter the 6-digit code it shows.</p>
          <Field label="Code from the app">
            <Input inputMode="numeric" autoComplete="one-time-code" maxLength={6} required value={code}
                   onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} />
          </Field>
          <div className="flex gap-2">
            <Button type="submit" busy={busy} disabled={code.length !== 6}>Turn on</Button>
            <Button type="button" variant="ghost" onClick={() => { setSetup(null); setCode(''); }}>Cancel</Button>
          </div>
        </form>
      ) : (
        <div className="flex items-center justify-between gap-4">
          <p className="text-sm text-slate-600">Stronger than emailed codes: the code is made on your phone, so it can&apos;t be intercepted.</p>
          <Button className="shrink-0" onClick={start} busy={busy}>Set up</Button>
        </div>
      )}
    </Card>
  );
}
