import { useState } from 'react';
import { api } from '../services/api.js';
import Icon from './icons.jsx';
import { Button, ErrorBanner, Field, Input, Notice } from './ui.jsx';

/** Asks for the 6-digit code of a PENDING_VERIFICATION transaction, with "send a new code". */
export default function OtpForm({ transactionId, demoOtp, onResult }) {
  const [otp, setOtp] = useState('');
  const [code, setCode] = useState(demoOtp || null);
  const [message, setMessage] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await api(`/transactions/${transactionId}/verify`, { method: 'POST', body: { otp } });
      setMessage(res.message);
      setOtp('');
      onResult(res);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const resend = async () => {
    setError(null);
    try {
      const res = await api(`/transactions/${transactionId}/resend-otp`, { method: 'POST' });
      setCode(res.demoOtp);
      setMessage(res.message);
      if (res.transaction.status !== 'PENDING_VERIFICATION') onResult(res);
    } catch (err) {
      setError(err);
    }
  };

  return (
    <form onSubmit={submit} className="space-y-3 rounded-xl border border-amber-200 bg-amber-50 p-4">
      <p className="flex items-center gap-2 text-sm font-semibold text-amber-800"><Icon name="key" className="h-4 w-4" /> Verify it&apos;s you</p>
      {code ? (
        <Notice tone="info" icon="mail">
          Your code is <span className="tabular font-semibold tracking-widest">{code}</span>
          <span className="block text-xs">Shown here because email isn&apos;t set up for this address (demo accounts use test domains).</span>
        </Notice>
      ) : !message && <p className="text-sm text-slate-700">We emailed you a 6-digit code. Have an authenticator app set up? Its current code works too.</p>}
      <ErrorBanner error={error} />
      {message && <p className="text-sm text-slate-700">{message}</p>}
      <Field label="6-digit code">
        <Input inputMode="numeric" autoComplete="one-time-code" pattern="\d{6}" maxLength={6} required value={otp}
               onChange={(e) => setOtp(e.target.value.replace(/\D/g, ''))} />
      </Field>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" busy={busy} disabled={otp.length !== 6}>Verify and pay</Button>
        <Button type="button" variant="ghost" icon="refresh" onClick={resend}>Send a new code</Button>
      </div>
    </form>
  );
}
