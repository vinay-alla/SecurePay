import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import Avatar from '../../components/Avatar.jsx';
import Icon from '../../components/icons.jsx';
import OtpForm from '../../components/OtpForm.jsx';
import { usePin } from '../../components/Pin.jsx';
import RiskPanel from '../../components/RiskPanel.jsx';
import { Button, Card, ErrorBanner, Input, Loading, Select, Tabs } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { api, dateTime, money, moneyShort, newIdempotencyKey } from '../../services/api.js';

const MODES = [
  { value: 'id', label: 'Pay ID', icon: 'sparkles', placeholder: 'name@securepay', hint: 'Their SecurePay Pay ID' },
  { value: 'phone', label: 'Mobile', icon: 'phone', placeholder: '98765 43210', hint: '10-digit mobile number linked to SecurePay' },
  { value: 'bank', label: 'Account', icon: 'wallet', placeholder: 'SP0123456789', hint: 'SecurePay account number' },
];

/** Big "₹ amount" input in the middle of the screen, payment-app style. */
function AmountInput({ value, onChange }) {
  const ref = useRef(null);
  useEffect(() => { ref.current?.focus(); }, []);
  return (
    <div className="flex items-center justify-center gap-1">
      <span className="text-3xl font-semibold text-slate-400">₹</span>
      <input ref={ref} className="amount-input w-48 bg-transparent text-center text-5xl font-bold text-slate-900 outline-none placeholder:text-slate-300"
             inputMode="decimal" placeholder="0" aria-label="Amount in rupees" value={value}
             onChange={(e) => {
               const v = e.target.value.replace(/[^\d.]/g, '');
               if (/^\d{0,6}(\.\d{0,2})?$/.test(v)) onChange(v);
             }} />
    </div>
  );
}

function Warnings({ payee, acknowledged, onAcknowledge }) {
  if (payee.warningLevel === 'NONE') {
    return (
      <p className="flex items-center justify-center gap-1.5 text-sm text-emerald-700">
        <Icon name="shieldCheck" className="h-4 w-4" /> {payee.merchant ? 'Verified merchant' : 'You have paid this person before'}
      </p>
    );
  }
  const danger = payee.warningLevel === 'DANGER';
  return (
    <div className={`rounded-2xl border p-4 text-sm ${danger ? 'border-rose-300 bg-rose-50 text-rose-800' : 'border-amber-200 bg-amber-50 text-amber-800'}`} role={danger ? 'alert' : undefined}>
      <p className="flex items-center gap-2 font-semibold">
        <Icon name="alert" className="h-5 w-5" /> {danger ? 'High-risk payee' : 'Check before you pay'}
      </p>
      <ul className="mt-2 space-y-1 pl-7">
        {payee.warnings.map((w) => <li key={w} className="list-disc">{w}</li>)}
      </ul>
      {danger && (
        <label className="mt-3 flex items-start gap-2 pl-1 font-medium">
          <input type="checkbox" className="mt-0.5 h-4 w-4 accent-rose-600" checked={acknowledged} onChange={(e) => onAcknowledge(e.target.checked)} />
          I know this person and understand the risk
        </label>
      )}
    </div>
  );
}

function Result({ result, payee, onUpdate, onNew }) {
  const t = result.transaction;
  const success = t.status === 'COMPLETED';
  const tone = {
    COMPLETED: ['bg-emerald-500', 'check', 'Payment successful'],
    PENDING_VERIFICATION: ['bg-amber-500', 'key', 'One more step'],
    HELD: ['bg-orange-500', 'eye', 'Payment on hold'],
    DECLINED: ['bg-rose-500', 'x', 'Payment blocked'],
    FAILED: ['bg-slate-500', 'x', 'Payment failed'],
  }[t.status] || ['bg-slate-500', 'info', t.status];

  return (
    <div className="mx-auto max-w-lg space-y-4 animate-slide">
      <Card>
        <div className="flex flex-col items-center text-center">
          <span className={`flex h-20 w-20 items-center justify-center rounded-full text-white shadow-lg animate-pop ${tone[0]}`}>
            <Icon name={tone[1]} className="h-10 w-10" />
          </span>
          <p className="mt-4 text-lg font-semibold text-slate-900">{tone[2]}</p>
          <p className="tabular mt-1 text-4xl font-bold text-slate-900">{money(t.amount)}</p>
          <p className="mt-1 text-sm text-slate-500">to {payee?.name || t.toName}{payee?.payId ? ` · ${payee.payId}` : ''}</p>
          <p className="mt-3 text-sm text-slate-600">{result.message}</p>
          {success && <p className="mt-2 text-xs text-slate-400">{dateTime(t.completedAt)} · Ref <span className="font-mono">{t.reference}</span></p>}
          {t.failureReason && !success && <p className="mt-2 text-sm text-rose-700">{t.failureReason}</p>}
        </div>
        {t.status === 'PENDING_VERIFICATION' && (
          <div className="mt-5">
            <OtpForm transactionId={t.id} demoOtp={result.demoOtp}
                     onResult={(r) => onUpdate({ ...r, demoOtp: r.transaction.status === 'PENDING_VERIFICATION' ? result.demoOtp : null })} />
          </div>
        )}
        <div className="mt-6 grid grid-cols-2 gap-2">
          <Button variant="secondary" onClick={onNew}>Pay someone else</Button>
          {payee?.userId ? (
            <Link to={`/app/people/${payee.userId}`} className="inline-flex items-center justify-center rounded-lg bg-primary px-4 py-2 text-sm font-semibold text-primary-fg hover:bg-primary-hover">
              View chat
            </Link>
          ) : <Link to={`/app/transactions/${t.id}`} className="inline-flex items-center justify-center rounded-lg bg-primary px-4 py-2 text-sm font-semibold text-primary-fg">Details</Link>}
        </div>
      </Card>
      {result.risk && result.risk.finalScore > 0 && (
        <Card title="Fraud Shield check" subtitle="Why we approved, challenged or stopped this payment">
          <RiskPanel risk={result.risk} />
        </Card>
      )}
    </div>
  );
}

export default function Pay() {
  const [params] = useSearchParams();
  const { toast } = useFeedback();
  const { requestPin, pinElement } = usePin();
  const [mode, setMode] = useState(params.get('mode') === 'phone' ? 'phone' : params.get('mode') === 'bank' ? 'bank' : 'id');
  const [to, setTo] = useState(params.get('to') || '');
  const [payee, setPayee] = useState(null);
  const [amount, setAmount] = useState(/^\d+(\.\d{1,2})?$/.test(params.get('amount') || '') ? params.get('amount') : '');
  const [note, setNote] = useState((params.get('note') || '').slice(0, 120));
  const [accounts, setAccounts] = useState([]);
  const [fromAccountId, setFromAccountId] = useState('');
  const [contacts, setContacts] = useState(null);
  const [search, setSearch] = useState('');
  const [acknowledged, setAcknowledged] = useState(false);
  const [result, setResult] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const idemKey = useRef(newIdempotencyKey());

  useEffect(() => {
    api('/accounts').then((a) => {
      setAccounts(a);
      const first = a.find((x) => x.status === 'ACTIVE');
      if (first) setFromAccountId(String(first.id));
    }).catch(() => {});
    api('/pay/contacts').then(setContacts).catch(() => setContacts([]));
  }, []);

  const lookup = async (value = to) => {
    if (!value.trim()) return;
    setBusy(true);
    setError(null);
    try {
      const p = await api(`/pay/resolve?to=${encodeURIComponent(value.trim())}`);
      // Pay exactly what was looked up: a typed account number must not be swapped for the primary account.
      setPayee({ ...p, target: value.trim() });
      setAcknowledged(false);
      idemKey.current = newIdempotencyKey();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  // Arriving from a scanned QR code or a "Pay" button: look the payee up straight away.
  useEffect(() => {
    // Runs once on arrival; lookup() shows its spinner straight away, which is the intended first render.
    if (params.get('to')) lookup(params.get('to')); // eslint-disable-line react-hooks/set-state-in-effect
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const pay = async () => {
    setError(null);
    try {
      const res = await requestPin({
        amount, payee: payee.name,
        warning: payee.warningLevel === 'DANGER' ? payee.warnings?.[0] : null,
        onPin: (pin) => api('/pay', { method: 'POST', idempotencyKey: idemKey.current,
          body: { to: payee.target, amount, note: note || null, fromAccountId: fromAccountId ? Number(fromAccountId) : null, pin } }),
      });
      if (res) setResult(res);
    } catch (err) {
      setError(err);
      toast(err, 'error');
    }
  };

  const reset = () => {
    setResult(null);
    setPayee(null);
    setTo('');
    setAmount('');
    setNote('');
    idemKey.current = newIdempotencyKey();
  };

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (contacts || []).filter((c) => !c.blocked && (!q || c.name.toLowerCase().includes(q) || (c.payId || '').includes(q)));
  }, [contacts, search]);

  if (result) return (<>{pinElement}<Result result={result} payee={payee} onUpdate={setResult} onNew={reset} /></>);

  const from = accounts.find((a) => String(a.id) === fromAccountId);
  const blockedByDanger = payee?.warningLevel === 'DANGER' && !acknowledged;
  const amountNumber = Number(amount);

  // Step 2: confirm payee and enter amount.
  if (payee) {
    return (
      <div className="mx-auto max-w-lg space-y-4">
        {pinElement}
        <button onClick={() => setPayee(null)} className="inline-flex items-center gap-1 text-sm font-medium text-brand-600 hover:underline">
          <Icon name="chevronRight" className="h-4 w-4 rotate-180" /> Change recipient
        </button>
        <Card>
          <div className="flex flex-col items-center text-center">
            <Avatar name={payee.name} id={payee.userId} merchant={payee.merchant} danger={payee.warningLevel === 'DANGER'} size="lg" />
            <p className="mt-3 flex items-center gap-1.5 text-lg font-semibold text-slate-900">
              {payee.name}
              {payee.verified && <Icon name="shieldCheck" className="h-5 w-5 text-emerald-600" title="Verified" />}
            </p>
            <p className="text-sm text-slate-500">{payee.payId} · <span className="font-mono">{payee.maskedAccount}</span></p>
            {payee.merchant && <p className="mt-1 rounded-full bg-emerald-50 px-2.5 py-0.5 text-xs font-medium capitalize text-emerald-700">Verified {payee.merchantCategory?.toLowerCase()} merchant</p>}
          </div>
          <div className="mt-6"><AmountInput value={amount} onChange={setAmount} /></div>
          <div className="mt-3 flex flex-wrap justify-center gap-2">
            {[100, 500, 1000, 2000].map((v) => (
              <button key={v} onClick={() => setAmount(String(v))} className="rounded-full border border-slate-200 px-3 py-1 text-xs font-medium text-slate-600 hover:bg-slate-50">{moneyShort(v)}</button>
            ))}
          </div>
          <div className="mx-auto mt-4 max-w-xs">
            <Input value={note} onChange={(e) => setNote(e.target.value.slice(0, 120))} placeholder="Add a note (optional)" aria-label="Note" />
          </div>
          <div className="mt-5"><Warnings payee={payee} acknowledged={acknowledged} onAcknowledge={setAcknowledged} /></div>
          {accounts.length > 1 && (
            <div className="mt-4">
              <label className="mb-1 block text-xs font-medium text-slate-500" htmlFor="pay-from">Pay from</label>
              <Select id="pay-from" value={fromAccountId} onChange={(e) => setFromAccountId(e.target.value)}>
                {accounts.map((a) => <option key={a.id} value={a.id} disabled={a.status !== 'ACTIVE'}>{a.type === 'SAVINGS' ? 'Savings' : 'Current'} · {a.accountNumber}</option>)}
              </Select>
            </div>
          )}
          <ErrorBanner error={error} />
          <Button className="mt-5 w-full !rounded-2xl !py-3 text-base" icon="lock"
                  disabled={!amountNumber || amountNumber < 1 || blockedByDanger || payee.blocked} onClick={pay}>
            Pay {amountNumber ? moneyShort(amount) : ''}
          </Button>
          {from && amountNumber > Number(from.availableBalance) && (
            <p className="mt-2 text-center text-xs text-rose-700">More than your available balance in this account.</p>
          )}
          <p className="mt-3 flex items-center justify-center gap-1.5 text-xs text-slate-400"><Icon name="shieldCheck" className="h-3.5 w-3.5" /> Every payment is checked by Fraud Shield before money moves</p>
        </Card>
      </div>
    );
  }

  // Step 1: choose who to pay.
  const current = MODES.find((m) => m.value === mode);
  return (
    <div className="mx-auto max-w-2xl space-y-4">
      {pinElement}
      <div>
        <h1 className="text-2xl font-bold tracking-tight text-slate-900">Pay & transfer</h1>
        <p className="mt-1 text-sm text-slate-500">Send money to anyone on SecurePay in seconds.</p>
      </div>
      <Card>
        <Tabs value={mode} onChange={(v) => { setMode(v); setTo(''); setError(null); }}
              tabs={MODES.map((m) => ({ value: m.value, label: m.label, icon: m.icon }))} />
        <form className="mt-4 flex gap-2" onSubmit={(e) => { e.preventDefault(); lookup(); }}>
          <div className="flex-1">
            <Input value={to} onChange={(e) => setTo(e.target.value)} placeholder={current.placeholder} aria-label={current.hint}
                   inputMode={mode === 'phone' ? 'tel' : 'text'} autoFocus />
          </div>
          <Button type="submit" busy={busy} disabled={!to.trim()}>Continue</Button>
        </form>
        <p className="mt-2 text-xs text-slate-500">{current.hint}. You will see the verified name before paying.</p>
        <ErrorBanner error={error} />
        <div className="mt-4 flex flex-wrap gap-2">
          <Link to="/app/qr" className="inline-flex items-center gap-1.5 rounded-full bg-indigo-50 px-3 py-1.5 text-xs font-semibold text-indigo-700"><Icon name="qr" className="h-4 w-4" /> Scan a QR code</Link>
          <Link to="/app/payments" className="inline-flex items-center gap-1.5 rounded-full bg-rose-50 px-3 py-1.5 text-xs font-semibold text-rose-700"><Icon name="receipt" className="h-4 w-4" /> Pay a bill</Link>
          <Link to="/app/schedules" className="inline-flex items-center gap-1.5 rounded-full bg-emerald-50 px-3 py-1.5 text-xs font-semibold text-emerald-700"><Icon name="calendar" className="h-4 w-4" /> Schedule a payment</Link>
        </div>
      </Card>

      <Card title="Recent" action={<Input value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Search" aria-label="Search contacts" />}>
        {!contacts ? <Loading rows={3} /> : filtered.length === 0 ? (
          <p className="py-6 text-center text-sm text-slate-500">No recent contacts{search ? ' match your search' : ' yet'}.</p>
        ) : (
          <ul className="divide-y divide-slate-100">
            {filtered.map((c) => (
              <li key={c.userId}>
                <button onClick={() => lookup(c.payId)} className="-mx-2 flex w-full items-center gap-3 rounded-xl px-2 py-2.5 text-left hover:bg-slate-50">
                  <Avatar name={c.name} id={c.userId} merchant={c.merchant} size="sm" />
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-medium text-slate-900">{c.name}</p>
                    <p className="truncate text-xs text-slate-500">{c.payId}</p>
                  </div>
                  <span className="text-right text-xs text-slate-500">
                    {c.lastDirection === 'SENT' ? 'You paid' : 'Paid you'}<br /><span className="tabular font-medium text-slate-700">{moneyShort(c.lastAmount)}</span>
                  </span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </div>
  );
}
