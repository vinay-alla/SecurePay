import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import AuthenticatorCard from '../../components/Authenticator.jsx';
import PasskeysCard from '../../components/Passkeys.jsx';
import { PinSetupDialog } from '../../components/Pin.jsx';
import { Button, Card, ErrorBanner, Field, Input, Loading, PageHeader, Select, Toggle } from '../../components/ui.jsx';
import { useAuth } from '../../context/AuthContext.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { LANGUAGES, usePreferences } from '../../context/Preferences.jsx';
import { api, dateTime } from '../../services/api.js';

function PaymentSettings() {
  const { user, updateUser } = useAuth();
  const { toast } = useFeedback();
  const [profile, setProfile] = useState(null);
  const [accounts, setAccounts] = useState([]);
  const [pinDialog, setPinDialog] = useState(false);

  const load = useCallback(() => {
    api('/pay/profile').then(setProfile).catch(() => {});
    api('/accounts').then(setAccounts).catch(() => {});
  }, []);
  useEffect(() => { load(); }, [load]);

  if (!profile) return <Card title="Payments"><Loading rows={2} /></Card>;

  const setPrimary = async (accountId) => {
    try {
      setProfile(await api('/pay/primary-account', { method: 'PUT', body: { accountId: Number(accountId) } }));
      toast('Money sent to your Pay ID will now arrive in this account');
    } catch (err) {
      toast(err, 'error');
    }
  };

  return (
    <Card title="Payments" subtitle="How people pay you, and how you approve payments">
      <div className="space-y-5">
        <div className="flex items-center justify-between gap-3 rounded-2xl bg-brand-50 p-4">
          <div className="min-w-0">
            <p className="text-xs font-medium text-brand-700">Your Pay ID</p>
            <p className="truncate text-lg font-semibold text-slate-900">{profile.payId}</p>
            <p className="text-xs text-slate-500">{profile.phone ? `Also reachable on ${profile.phone}` : 'Add a mobile number below so people can pay you by phone.'}</p>
          </div>
          <Button variant="secondary" icon="copy" onClick={() => navigator.clipboard?.writeText(profile.payId).then(() => toast('Pay ID copied'), () => {})}>Copy</Button>
        </div>
        <Field label="Receive money into">
          <Select value={profile.primaryAccountId || ''} onChange={(e) => setPrimary(e.target.value)}>
            {accounts.filter((a) => a.status !== 'CLOSED').map((a) => (
              <option key={a.id} value={a.id}>{a.type === 'SAVINGS' ? 'Savings' : 'Current'} · {a.accountNumber}</option>
            ))}
          </Select>
        </Field>
        <div className="flex items-center justify-between gap-4">
          <div>
            <p className="text-sm font-medium text-slate-800">Payment PIN</p>
            <p className="text-xs text-slate-500">{profile.pinSet ? 'Set. Needed for every payment and balance check. 3 wrong tries lock payments for 30 minutes.' : 'Not set yet. You need it before you can pay.'}</p>
          </div>
          <Button variant={profile.pinSet ? 'secondary' : 'primary'} icon="key" onClick={() => setPinDialog(true)}>{profile.pinSet ? 'Change PIN' : 'Set PIN'}</Button>
        </div>
      </div>
      {pinDialog && (
        <PinSetupDialog changing={profile.pinSet} onClose={() => setPinDialog(false)}
                        onDone={() => { setPinDialog(false); updateUser({ ...user, pinSet: true }); toast('Payment PIN saved'); load(); }} />
      )}
    </Card>
  );
}

export default function Security() {
  const { user, updateUser, finish, logout } = useAuth();
  const { t, setLanguage } = usePreferences();
  const { toast, confirm } = useFeedback();
  const navigate = useNavigate();
  const [devices, setDevices] = useState(null);
  const [history, setHistory] = useState(null);
  const [sessions, setSessions] = useState(null);
  const [profile, setProfile] = useState({ fullName: user.fullName, phone: user.phone || '', preferredLanguage: user.preferredLanguage || 'en' });
  const [pw, setPw] = useState({ currentPassword: '', newPassword: '' });
  const [error, setError] = useState(null);

  const load = useCallback(() => {
    api('/auth/devices').then(setDevices).catch(setError);
    api('/auth/sessions').then(setSessions).catch(setError);
    api('/auth/login-history?size=15').then((r) => setHistory(r.items)).catch(setError);
  }, []);
  useEffect(() => { load(); }, [load]);

  const saveProfile = async (e) => {
    e.preventDefault();
    setError(null);
    try {
      const next = await api('/auth/profile', { method: 'PATCH', body: profile });
      updateUser(next);
      setLanguage(next.preferredLanguage);
      toast('Profile saved');
    } catch (err) {
      setError(err);
    }
  };

  const setTwoFactor = async (enabled) => {
    try {
      updateUser(await api('/auth/profile', { method: 'PATCH', body: { twoFactorEnabled: enabled } }));
      toast(enabled ? 'Two-step sign-in is on' : 'Two-step sign-in is off', enabled ? 'success' : 'info');
    } catch (err) {
      toast(err, 'error');
    }
  };

  const changePassword = async (e) => {
    e.preventDefault();
    setError(null);
    try {
      finish(await api('/auth/change-password', { method: 'POST', body: pw })); // new token: old sessions are revoked
      setPw({ currentPassword: '', newPassword: '' });
      toast('Password updated. Other devices were signed out.');
    } catch (err) {
      setError(err);
    }
  };

  const logoutAll = async () => {
    const ok = await confirm({ title: 'Sign out on every device?', message: 'Including this one. You will need to sign in again.', confirmLabel: 'Sign out everywhere', danger: true });
    if (!ok) return;
    await api('/auth/logout-all', { method: 'POST' }).catch(() => {});
    await logout();
    navigate('/login');
  };

  const endSession = async (s) => {
    const ok = await confirm({ title: 'Sign out this browser?', message: `${describeAgent(s.userAgent)}, last used ${dateTime(s.lastUsedAt)}. It will need the password again.`, confirmLabel: 'Sign it out', danger: true });
    if (!ok) return;
    await api(`/auth/sessions/${s.id}`, { method: 'DELETE' }).then(() => toast('That browser was signed out')).catch((err) => toast(err, 'error'));
    load();
  };

  const toggle = async (d) => {
    await api(`/auth/devices/${d.id}?trusted=${!d.trusted}`, { method: 'PATCH' }).catch((err) => toast(err, 'error'));
    load();
  };

  return (
    <>
      <PageHeader icon="shield" title={t('nav.security')} subtitle="Pay ID, payment PIN, profile, sign-in protection and devices." />
      <ErrorBanner error={error} />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <div className="lg:col-span-2"><PaymentSettings /></div>
        <Card title="Profile">
          <form onSubmit={saveProfile} className="space-y-4">
            <Field label="Full name" error={error?.fieldErrors?.fullName}><Input required maxLength={120} value={profile.fullName} onChange={(e) => setProfile({ ...profile, fullName: e.target.value })} /></Field>
            <Field label="Email" hint={user.emailVerified ? 'Verified' : 'Not verified yet: verify it from the dashboard.'}><Input value={user.email} disabled /></Field>
            <Field label="Mobile number" hint="So people can pay you by phone number." error={error?.fieldErrors?.phone}><Input type="tel" value={profile.phone} onChange={(e) => setProfile({ ...profile, phone: e.target.value })} placeholder="+91 98765 43210" /></Field>
            <Field label={t('top.language')}>
              <Select value={profile.preferredLanguage} onChange={(e) => setProfile({ ...profile, preferredLanguage: e.target.value })}>
                {LANGUAGES.map((l) => <option key={l.code} value={l.code}>{l.label}</option>)}
              </Select>
            </Field>
            <Button type="submit">{t('common.save')}</Button>
          </form>
        </Card>

        <div className="space-y-4">
          <Card title="Sign-in protection">
            <div className="space-y-5">
              <Toggle label="Two-step verification (email code)" description="Ask for a one-time emailed code every time you sign in. An authenticator app, if set up, is used instead."
                      checked={user.twoFactorEnabled} onChange={setTwoFactor} />
              <div className="flex items-center justify-between gap-4">
                <div>
                  <p className="text-sm font-medium text-slate-800">Sign out everywhere</p>
                  <p className="text-xs text-slate-500">Ends every session, on all devices, immediately.</p>
                </div>
                <Button variant="secondary" icon="logout" onClick={logoutAll}>Sign out all</Button>
              </div>
            </div>
          </Card>
          <PasskeysCard />
          <AuthenticatorCard />
          <Card title="Change password">
            <form onSubmit={changePassword} className="space-y-4">
              <Field label="Current password"><Input type="password" autoComplete="current-password" required value={pw.currentPassword} onChange={(e) => setPw({ ...pw, currentPassword: e.target.value })} /></Field>
              <Field label="New password" error={error?.fieldErrors?.newPassword} hint="8+ characters with upper and lower case, a number and a symbol">
                <Input type="password" autoComplete="new-password" required value={pw.newPassword} onChange={(e) => setPw({ ...pw, newPassword: e.target.value })} />
              </Field>
              <Button type="submit">Update password</Button>
            </form>
          </Card>
        </div>

        <Card title="Active sessions" subtitle="Browsers signed in to your account right now" className="lg:col-span-2">
          {!sessions ? <Loading rows={2} /> : (
            <ul className="divide-y divide-slate-100">
              {sessions.map((s) => (
                <li key={s.id} className="flex items-center justify-between gap-3 py-3">
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-slate-900">
                      {describeAgent(s.userAgent)}{s.current && <span className="ml-2 rounded bg-emerald-50 px-1.5 text-xs text-emerald-800">this browser</span>}
                    </p>
                    <p className="text-xs text-slate-500">
                      Signed in {dateTime(s.createdAt)} · last active {dateTime(s.lastUsedAt)}{s.ipAddress && s.ipAddress !== 'hidden' ? ` · IP ${s.ipAddress}` : ''}
                    </p>
                  </div>
                  {!s.current && <Button variant="secondary" icon="logout" onClick={() => endSession(s)}>Sign out</Button>}
                </li>
              ))}
            </ul>
          )}
          <p className="mt-3 text-xs text-slate-500">Each browser stays signed in for up to 7 days without use. If a stolen copy of a sign-in is used, SecurePay notices, ends that session and warns you.</p>
        </Card>

        <Card title="Devices" className="lg:col-span-2">
          {!devices ? <Loading rows={2} /> : (
            <ul className="divide-y divide-slate-100">
              {devices.map((d) => (
                <li key={d.id} className="flex items-center justify-between gap-3 py-3">
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-slate-900">
                      {d.label || d.deviceId}{d.current && <span className="ml-2 rounded bg-brand-50 px-1.5 text-xs text-brand-800">this device</span>}
                    </p>
                    <p className="text-xs text-slate-500">{d.trusted ? 'Trusted' : 'Not trusted'} · last seen {dateTime(d.lastSeenAt)}</p>
                  </div>
                  <Button variant="secondary" onClick={() => toggle(d)}>{d.trusted ? 'Remove trust' : 'Trust'}</Button>
                </li>
              ))}
            </ul>
          )}
          <p className="mt-3 text-xs text-slate-500">Payments from untrusted devices get extra risk points. Completing a one-time code on a device trusts it automatically.</p>
        </Card>

        <Card title="Recent sign-ins" className="lg:col-span-2">
          {!history ? <Loading rows={3} /> : (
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

/** "Chrome on Windows" from a browser's user-agent text. */
export function describeAgent(ua) {
  if (!ua) return 'Unknown browser';
  const browser = /Edg\//.test(ua) ? 'Edge' : /Chrome\//.test(ua) ? 'Chrome' : /Firefox\//.test(ua) ? 'Firefox' : /Safari\//.test(ua) ? 'Safari' : 'Browser';
  const os = /Windows/.test(ua) ? 'Windows' : /Android/.test(ua) ? 'Android' : /iPhone|iPad/.test(ua) ? 'iOS' : /Mac OS/.test(ua) ? 'macOS' : /Linux/.test(ua) ? 'Linux' : '';
  return os ? `${browser} on ${os}` : browser;
}
