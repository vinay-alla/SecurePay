import { useCallback, useEffect, useState } from 'react';
import { useFeedback } from '../context/Feedback.jsx';
import { api, dateTime } from '../services/api.js';
import { addPasskey, passkeysSupported } from '../services/passkeys.js';
import { Button, Card, ErrorBanner, Field, Input } from './ui.jsx';

/** Passkeys: sign in with a fingerprint, face or device PIN instead of password and code. */
export default function PasskeysCard() {
  const { toast, confirm } = useFeedback();
  const [list, setList] = useState(null);
  const [form, setForm] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => api('/auth/passkeys').then(setList).catch(setError), []);
  useEffect(() => { load(); }, [load]);

  const add = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      if (await addPasskey(form.password, form.label)) {
        setForm(null);
        toast('Passkey added. You can sign in with it from now on.');
        await load();
      }
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const remove = async (key) => {
    if (!(await confirm({ title: `Remove "${key.label}"?`, message: 'It will no longer sign you in. Your password keeps working.', confirmLabel: 'Remove', danger: true }))) return;
    try {
      await api(`/auth/passkeys/${key.id}`, { method: 'DELETE' });
      toast('Passkey removed', 'info');
      await load();
    } catch (err) {
      setError(err);
    }
  };

  return (
    <Card title="Passkeys" subtitle="Sign in with your fingerprint, face or device PIN. No password or code to type, and it can't be phished.">
      <ErrorBanner error={error} />
      <ul className="divide-y divide-slate-100">
        {list?.map((k) => (
          <li key={k.id} className="flex items-center justify-between gap-4 py-2">
            <div className="min-w-0">
              <p className="truncate text-sm font-medium text-slate-800">{k.label}</p>
              <p className="text-xs text-slate-500">Added {dateTime(k.createdAt)} · {k.lastUsedAt ? `last used ${dateTime(k.lastUsedAt)}` : 'not used yet'}</p>
            </div>
            <Button variant="secondary" onClick={() => remove(k)} aria-label={`Remove passkey ${k.label}`}>Remove</Button>
          </li>
        ))}
      </ul>
      {!passkeysSupported() ? (
        <p className="text-sm text-slate-600">This browser does not support passkeys.</p>
      ) : form ? (
        <form onSubmit={add} className="mt-3 space-y-3">
          <Field label="Name" hint="So you can tell your passkeys apart.">
            <Input required maxLength={60} value={form.label} onChange={(e) => setForm({ ...form, label: e.target.value })} />
          </Field>
          <Field label="Your password">
            <Input type="password" autoComplete="current-password" required value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} />
          </Field>
          <div className="flex gap-2">
            <Button type="submit" busy={busy}>Continue</Button>
            <Button type="button" variant="ghost" onClick={() => { setForm(null); setError(null); }}>Cancel</Button>
          </div>
        </form>
      ) : (
        <Button className="mt-3" icon="key" onClick={() => setForm({ label: 'This device', password: '' })}>Add a passkey</Button>
      )}
    </Card>
  );
}
