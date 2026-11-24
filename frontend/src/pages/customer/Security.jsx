import { useCallback, useEffect, useState } from 'react';
import { Button, Card, ErrorBanner, Field, Input, Loading, Notice, PageHeader } from '../../components/ui.jsx';
import { api, dateTime } from '../../services/api.js';

export default function Security() {
  const [devices, setDevices] = useState(null);
  const [history, setHistory] = useState(null);
  const [pw, setPw] = useState({ currentPassword: '', newPassword: '' });
  const [pwMessage, setPwMessage] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback(() => {
    api('/auth/devices').then(setDevices).catch(setError);
    api('/auth/login-history?size=15').then((r) => setHistory(r.items)).catch(setError);
  }, []);
  useEffect(() => { load(); }, [load]);

  const changePassword = async (e) => {
    e.preventDefault();
    setError(null);
    setPwMessage(null);
    try {
      await api('/auth/change-password', { method: 'POST', body: pw });
      setPw({ currentPassword: '', newPassword: '' });
      setPwMessage('Password updated. For the next 24 hours large transfers get extra checks, in case someone else changed it.');
    } catch (err) {
      setError(err);
    }
  };

  const toggle = async (d) => {
    await api(`/auth/devices/${d.id}?trusted=${!d.trusted}`, { method: 'PATCH' }).catch(setError);
    load();
  };

  return (
    <>
      <PageHeader title="Security" subtitle="Password, recognised devices and sign-in history." />
      <ErrorBanner error={error} />
      <div className="grid gap-4 lg:grid-cols-2">
        <Card title="Change password">
          {pwMessage && <div className="mb-4"><Notice tone="success">{pwMessage}</Notice></div>}
          <form onSubmit={changePassword} className="space-y-4">
            <Field label="Current password">
              <Input type="password" autoComplete="current-password" required value={pw.currentPassword}
                     onChange={(e) => setPw({ ...pw, currentPassword: e.target.value })} />
            </Field>
            <Field label="New password" error={error?.fieldErrors?.newPassword} hint="8+ characters with upper and lower case, a number and a symbol">
              <Input type="password" autoComplete="new-password" required value={pw.newPassword}
                     onChange={(e) => setPw({ ...pw, newPassword: e.target.value })} />
            </Field>
            <Button type="submit">Update password</Button>
          </form>
        </Card>
        <Card title="Devices">
          {!devices ? <Loading /> : (
            <ul className="divide-y divide-slate-100">
              {devices.map((d) => (
                <li key={d.id} className="flex items-center justify-between gap-3 py-3">
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-slate-900">
                      {d.label || d.deviceId}{d.current && <span className="ml-2 rounded bg-brand-50 px-1.5 text-xs text-brand-800">this device</span>}
                    </p>
                    <p className="text-xs text-slate-500">
                      {d.trusted ? 'Trusted' : 'Not trusted'} &middot; last seen {dateTime(d.lastSeenAt)}
                    </p>
                  </div>
                  <Button variant="secondary" onClick={() => toggle(d)}>{d.trusted ? 'Remove trust' : 'Trust'}</Button>
                </li>
              ))}
            </ul>
          )}
          <p className="mt-3 text-xs text-slate-500">Payments from untrusted devices get extra risk points. Completing an OTP check trusts the device automatically.</p>
        </Card>
        <Card title="Recent sign-ins" className="lg:col-span-2">
          {!history ? <Loading /> : (
            <div className="-mx-5 overflow-x-auto">
              <table className="w-full min-w-[560px] text-sm">
                <thead className="text-left text-xs uppercase tracking-wide text-slate-500">
                  <tr><th className="px-5 py-2">When</th><th className="px-2 py-2">Result</th><th className="px-2 py-2">IP</th><th className="px-5 py-2">Browser</th></tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {history.map((h, i) => (
                    <tr key={i}>
                      <td className="whitespace-nowrap px-5 py-2 text-slate-600">{dateTime(h.at)}</td>
                      <td className={`px-2 py-2 font-medium ${h.success ? 'text-emerald-700' : 'text-rose-700'}`}>{h.success ? 'Success' : 'Failed'}</td>
                      <td className="tabular px-2 py-2 text-slate-600">{h.ipAddress}</td>
                      <td className="max-w-xs truncate px-5 py-2 text-slate-500">{h.userAgent}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </Card>
      </div>
    </>
  );
}
