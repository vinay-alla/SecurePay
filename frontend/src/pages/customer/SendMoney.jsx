import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import OtpForm from '../../components/OtpForm.jsx';
import RiskPanel from '../../components/RiskPanel.jsx';
import { Button, Card, ErrorBanner, Field, Input, Loading, Notice, PageHeader, Select, StatusBadge } from '../../components/ui.jsx';
import { api, CATEGORIES, money, newIdempotencyKey } from '../../services/api.js';

const tones = { COMPLETED: 'success', PENDING_VERIFICATION: 'warning', HELD: 'warning', DECLINED: 'danger', FAILED: 'danger' };

export default function SendMoney() {
  const [accounts, setAccounts] = useState(null);
  const [beneficiaries, setBeneficiaries] = useState([]);
  const [params] = useSearchParams();
  // Pre-filled when arriving from a scanned QR code (/app/send?to=SP...&amount=...&note=...).
  const [form, setForm] = useState({
    fromAccountId: '',
    toAccountNumber: (params.get('to') || '').toUpperCase().slice(0, 20),
    amount: /^\d+(\.\d{1,2})?$/.test(params.get('amount') || '') ? params.get('amount') : '',
    category: 'TRANSFER',
    description: (params.get('note') || '').slice(0, 255),
  });
  // The idempotency key belongs to this one payment attempt. If the network fails and the user presses
  // Send again, the same key is reused, so the server can never execute the payment twice.
  const [idemKey, setIdemKey] = useState(newIdempotencyKey);
  const [result, setResult] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    Promise.all([api('/accounts'), api('/beneficiaries')])
      .then(([accs, bens]) => {
        setAccounts(accs);
        setBeneficiaries(bens);
        const firstActive = accs.find((a) => a.status === 'ACTIVE');
        if (firstActive) setForm((f) => ({ ...f, fromAccountId: String(firstActive.id) }));
      })
      .catch(setError);
  }, []);

  const set = (k) => (e) => {
    setForm({ ...form, [k]: e.target.value });
    setIdemKey(newIdempotencyKey()); // changed details = a different payment
  };

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await api('/transactions/transfer', {
        method: 'POST',
        idempotencyKey: idemKey,
        body: { ...form, fromAccountId: Number(form.fromAccountId), description: form.description || undefined },
      });
      setResult(res);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const reset = () => {
    setResult(null);
    setIdemKey(newIdempotencyKey());
    setForm((f) => ({ ...f, toAccountNumber: '', amount: '', description: '' }));
    api('/accounts').then(setAccounts);
  };

  if (!accounts) return error ? <ErrorBanner error={error} /> : <Loading />;
  const from = accounts.find((a) => String(a.id) === form.fromAccountId);
  const ownOthers = accounts.filter((a) => String(a.id) !== form.fromAccountId);

  if (result) {
    const t = result.transaction;
    return (
      <>
        <PageHeader title="Payment result" />
        <div className="grid gap-4 lg:grid-cols-2">
          <Card>
            <div className="flex items-center justify-between">
              <p className="tabular text-2xl font-semibold">{money(t.amount)}</p>
              <StatusBadge status={t.status} />
            </div>
            <p className="mt-1 text-sm text-slate-500">to {t.toName} &middot; {t.toAccountNumber}</p>
            <div className="mt-4"><Notice tone={tones[t.status]}>{result.message}</Notice></div>
            {result.replayed && <p className="mt-2 text-xs text-slate-500">This was a repeated submission; the original result is shown.</p>}
            {t.status === 'PENDING_VERIFICATION' && (
              <div className="mt-4">
                <OtpForm transactionId={t.id} demoOtp={result.demoOtp} onResult={(r) => setResult({ ...r, demoOtp: r.transaction.status === 'PENDING_VERIFICATION' ? result.demoOtp : null })} />
              </div>
            )}
            <div className="mt-5 flex gap-2">
              <Button onClick={reset}>New payment</Button>
              <Link to={`/app/transactions/${t.id}`} className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50">Details</Link>
            </div>
          </Card>
          {result.risk ? (
            <Card title="Why this decision?"><RiskPanel risk={result.risk} /></Card>
          ) : (
            <Card title="Why this decision?">
              <p className="text-sm text-slate-600">This payment failed a mandatory check before any risk scoring. Mandatory checks (frozen account, insufficient funds, limits) can never be overridden.</p>
            </Card>
          )}
        </div>
      </>
    );
  }

  return (
    <>
      <PageHeader icon="send" title="Send money" subtitle="Every payment is risk-scored before money moves."
                  action={
                    <div className="flex gap-2">
                      <Link to="/app/qr" className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-surface px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50">Scan QR</Link>
                      <Link to="/app/schedules" className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-surface px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50">Schedule instead</Link>
                    </div>
                  } />
      <div className="grid gap-4 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <ErrorBanner error={error} />
          <form onSubmit={submit} className="space-y-4">
            <Field label="From">
              <Select value={form.fromAccountId} onChange={set('fromAccountId')} required>
                {accounts.map((a) => (
                  <option key={a.id} value={a.id} disabled={a.status !== 'ACTIVE'}>
                    {a.accountNumber} &middot; {a.type.toLowerCase()} &middot; {money(a.availableBalance)} {a.status !== 'ACTIVE' ? `(${a.status.toLowerCase()})` : ''}
                  </option>
                ))}
              </Select>
            </Field>
            <Field label="To account number" hint="Pick a saved beneficiary or one of your own accounts, or type any SecurePay account number.">
              <Input value={form.toAccountNumber} onChange={set('toAccountNumber')} required placeholder="SP0123456789" list="recipients" />
              <datalist id="recipients">
                {beneficiaries.map((b) => <option key={b.id} value={b.accountNumber}>{b.nickname}</option>)}
                {ownOthers.map((a) => <option key={a.id} value={a.accountNumber}>My {a.type.toLowerCase()} account</option>)}
              </datalist>
            </Field>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field label="Amount (INR)" error={error?.fieldErrors?.amount} hint={from ? `Available ${money(from.availableBalance)}` : null}>
                <Input type="number" min="0.01" step="0.01" required value={form.amount} onChange={set('amount')} />
              </Field>
              <Field label="Category">
                <Select value={form.category} onChange={set('category')}>
                  {CATEGORIES.map((c) => <option key={c} value={c}>{c.charAt(0) + c.slice(1).toLowerCase()}</option>)}
                </Select>
              </Field>
            </div>
            <Field label="Note (optional)">
              <Input maxLength={255} value={form.description} onChange={set('description')} />
            </Field>
            <Button type="submit" disabled={busy}>{busy ? 'Checking and sending...' : 'Send'}</Button>
          </form>
        </Card>
        <Card title="Saved beneficiaries" action={<Link to="/app/beneficiaries" className="text-sm text-brand-700">Manage</Link>}>
          {beneficiaries.length === 0 ? (
            <p className="text-sm text-slate-500">None yet. First payments to new people get extra checks.</p>
          ) : (
            <ul className="space-y-1">
              {beneficiaries.map((b) => (
                <li key={b.id}>
                  <button type="button" className="w-full rounded-lg px-2 py-2 text-left hover:bg-slate-50"
                          onClick={() => { setForm({ ...form, toAccountNumber: b.accountNumber }); setIdemKey(newIdempotencyKey()); }}>
                    <p className="text-sm font-medium">{b.nickname}</p>
                    <p className="tabular text-xs text-slate-500">{b.accountNumber} &middot; {b.holderName}</p>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </>
  );
}
