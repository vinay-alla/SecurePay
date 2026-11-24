import { useState } from 'react';
import { api } from '../services/api.js';
import { Button, ErrorBanner, Field, Input, Notice } from './ui.jsx';

/** Asks for the 6-digit code of a PENDING_VERIFICATION transaction. */
export default function OtpForm({ transactionId, demoOtp, onResult }) {
  const [otp, setOtp] = useState('');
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

  return (
    <form onSubmit={submit} className="space-y-3 rounded-lg border border-amber-200 bg-amber-50/50 p-4">
      <p className="text-sm font-medium text-amber-900">Verify it&apos;s you</p>
      {demoOtp && (
        <Notice tone="info">
          Simulated SMS: your code is <span className="tabular font-semibold tracking-widest">{demoOtp}</span>
          <span className="block text-xs">Shown only because the backend runs in demo mode.</span>
        </Notice>
      )}
      <ErrorBanner error={error} />
      {message && <p className="text-sm text-slate-700">{message}</p>}
      <Field label="6-digit code">
        <Input inputMode="numeric" pattern="\d{6}" maxLength={6} required value={otp}
               onChange={(e) => setOtp(e.target.value.replace(/\D/g, ''))} />
      </Field>
      <Button type="submit" disabled={busy || otp.length !== 6}>{busy ? 'Checking...' : 'Verify and pay'}</Button>
    </form>
  );
}
