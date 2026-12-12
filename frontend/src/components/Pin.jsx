import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useAuth } from '../context/AuthContext.jsx';
import { api, initials, moneyShort } from '../services/api.js';
import Icon from './icons.jsx';
import { Button, ErrorBanner, Field, Input, Modal } from './ui.jsx';

const KEYS = ['1', '2', '3', '4', '5', '6', '7', '8', '9', 'back', '0', 'ok'];

/** Errors that mean "the PIN step failed" (keep the pad open) rather than "the payment failed". */
const isPinError = (e) => e?.status === 423 || e?.status === 428 || (e?.status === 400 && /PIN/i.test(e.message));

/** Full-screen-on-mobile PIN keypad. Calls onPin(pin); if that throws a PIN error it shows it and lets you retry. */
export function PinPad({ title = 'Enter payment PIN', amount, payee, warning, onPin, onClose }) {
  const [pin, setPin] = useState('');
  const [error, setError] = useState(null);
  const [locked, setLocked] = useState(false);
  const [busy, setBusy] = useState(false);
  const [shake, setShake] = useState(0);

  const submit = useCallback(async (value) => {
    if (value.length < 4 || busy || locked) return;
    setBusy(true);
    setError(null);
    try {
      await onPin(value);
    } catch (err) {
      setError(err.message);
      setPin('');
      setShake((s) => s + 1);
      if (err.status === 423) setLocked(true);
    } finally {
      setBusy(false);
    }
  }, [busy, locked, onPin]);

  const press = useCallback((k) => {
    if (busy || locked) return;
    if (k === 'back') setPin((p) => p.slice(0, -1));
    else if (k === 'ok') submit(pin);
    else setPin((p) => (p.length < 6 ? p + k : p));
  }, [busy, locked, pin, submit]);

  useEffect(() => {
    const onKey = (e) => {
      if (/^\d$/.test(e.key)) press(e.key);
      else if (e.key === 'Backspace') press('back');
      else if (e.key === 'Enter') press('ok');
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [press]);

  return (
    <Modal title={title} onClose={onClose}>
      {(amount || payee) && (
        <div className="-mt-1 mb-4 flex items-center gap-3 rounded-2xl bg-slate-50 p-3">
          {payee && <span className="flex h-10 w-10 items-center justify-center rounded-full bg-brand-100 text-sm font-semibold text-brand-700">{initials(payee)}</span>}
          <div className="min-w-0 flex-1">
            {payee && <p className="truncate text-sm font-medium text-slate-800">Paying {payee}</p>}
            {amount && <p className="tabular text-xl font-bold text-slate-900">{moneyShort(amount)}</p>}
          </div>
          <Icon name="lock" className="h-5 w-5 text-secure" />
        </div>
      )}
      {/* The last chance to stop a scam: repeat the warning right where the customer approves. */}
      {warning && (
        <div role="alert" className="mb-3 flex gap-2 rounded-xl bg-rose-100 p-3 text-xs text-rose-800">
          <Icon name="alert" className="mt-0.5 h-4 w-4 shrink-0" />
          <p><span className="font-semibold">{warning}</span> Entering your PIN sends money that usually cannot be recovered.</p>
        </div>
      )}
      <div key={shake} className={`flex justify-center gap-3 py-2 ${shake ? 'animate-shake' : ''}`} aria-live="polite" aria-label={`${pin.length} digits entered`}>
        {Array.from({ length: 6 }).map((_, i) => (
          <span key={i} className={`h-3.5 w-3.5 rounded-full border-2 transition ${i < pin.length ? 'border-brand-600 bg-brand-600' : i < 4 ? 'border-slate-300' : 'border-slate-200 border-dashed'}`} />
        ))}
      </div>
      <p className={`min-h-5 text-center text-sm ${error ? 'text-rose-700' : 'text-slate-500'}`} role={error ? 'alert' : undefined}>
        {error || '4 to 6 digits. Never share your PIN with anyone, including SecurePay staff.'}
      </p>
      <div className="mx-auto mt-3 grid max-w-xs grid-cols-3 gap-2">
        {KEYS.map((k) => (
          <button key={k} type="button" onClick={() => press(k)} disabled={busy || locked || (k === 'ok' && pin.length < 4)}
                  aria-label={k === 'back' ? 'Delete' : k === 'ok' ? 'Confirm PIN' : k}
                  className={`flex h-14 items-center justify-center rounded-2xl text-xl font-semibold transition active:scale-95 disabled:opacity-40 ${
                    k === 'ok' ? 'bg-primary text-primary-fg hover:bg-primary-hover' : 'bg-slate-100 text-slate-800 hover:bg-slate-200'}`}>
            {k === 'back' ? <Icon name="arrowDownLeft" className="h-5 w-5 rotate-45" /> : k === 'ok' ? (busy ? '…' : <Icon name="check" className="h-6 w-6" />) : k}
          </button>
        ))}
      </div>
      <p className="mt-4 flex items-center justify-center gap-1.5 text-xs text-slate-400">
        <Icon name="shieldCheck" className="h-3.5 w-3.5" /> Protected by SecurePay Shield
      </p>
    </Modal>
  );
}

/** Sets or changes the payment PIN. Needs the login password so a stolen session cannot change it. */
export function PinSetupDialog({ changing = false, onDone, onClose }) {
  const [form, setForm] = useState({ pin: '', confirm: '', password: '' });
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const digits = (v) => v.replace(/\D/g, '').slice(0, 6);

  const submit = async (e) => {
    e.preventDefault();
    if (form.pin !== form.confirm) {
      setError('The two PINs do not match');
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await api('/pay/pin', { method: 'PUT', body: { pin: form.pin, password: form.password } });
      onDone();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal title={changing ? 'Change payment PIN' : 'Set your payment PIN'} onClose={onClose}>
      <p className="-mt-2 mb-4 text-sm text-slate-500">
        You will enter this PIN to approve every payment. Choose 4 to 6 digits that are not easy to guess (no 1234 or 1111).
      </p>
      <form onSubmit={submit} className="space-y-4">
        <ErrorBanner error={error} />
        <div className="grid grid-cols-2 gap-3">
          <Field label="New PIN"><Input type="password" inputMode="numeric" autoComplete="new-password" required value={form.pin}
                                         onChange={(e) => setForm({ ...form, pin: digits(e.target.value) })} /></Field>
          <Field label="Confirm PIN"><Input type="password" inputMode="numeric" autoComplete="new-password" required value={form.confirm}
                                             onChange={(e) => setForm({ ...form, confirm: digits(e.target.value) })} /></Field>
        </div>
        <Field label="Your login password"><Input type="password" autoComplete="current-password" required value={form.password}
                                                   onChange={(e) => setForm({ ...form, password: e.target.value })} /></Field>
        <Button type="submit" className="w-full" busy={busy} disabled={form.pin.length < 4}>Save PIN</Button>
      </form>
    </Modal>
  );
}

/**
 * const { requestPin, pinElement } = usePin();
 * const result = await requestPin({ amount, payee, onPin: (pin) => api(..., { pin }) });
 * Resolves with onPin's result, or null if the customer cancels. Non-PIN errors are rejected to the caller.
 * If the customer has no PIN yet, the setup dialog is shown first.
 */
export function usePin() {
  const { user, updateUser } = useAuth();
  const [state, setState] = useState(null);
  const stateRef = useRef(null);
  useLayoutEffect(() => { stateRef.current = state; });

  const requestPin = useCallback((options) => new Promise((resolve, reject) => {
    setState({ mode: user?.pinSet ? 'pin' : 'setup', options, resolve, reject });
  }), [user?.pinSet]);

  const close = (value) => {
    stateRef.current?.resolve(value);
    setState(null);
  };

  let pinElement = null;
  if (state?.mode === 'setup') {
    pinElement = (
      <PinSetupDialog onClose={() => close(null)}
                      onDone={() => { updateUser({ ...user, pinSet: true }); setState({ ...state, mode: 'pin' }); }} />
    );
  } else if (state?.mode === 'pin') {
    pinElement = (
      <PinPad title={state.options.title} amount={state.options.amount} payee={state.options.payee} warning={state.options.warning}
              onClose={() => close(null)}
              onPin={async (pin) => {
                try {
                  const result = await state.options.onPin(pin);
                  close(result);
                } catch (err) {
                  if (err?.status === 428 && /Set a payment PIN/i.test(err.message)) {
                    setState({ ...state, mode: 'setup' });
                    return;
                  }
                  if (isPinError(err)) throw err; // shown inside the pad
                  stateRef.current?.reject(err);
                  setState(null);
                }
              }} />
    );
  }
  return { requestPin, pinElement };
}
