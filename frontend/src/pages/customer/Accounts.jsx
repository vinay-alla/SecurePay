import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import Icon from '../../components/icons.jsx';
import { usePin } from '../../components/Pin.jsx';
import { Button, Card, ErrorBanner, Field, Input, Loading, Modal, Notice, PageHeader, Progress, Select, StatusBadge } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, money, newIdempotencyKey } from '../../services/api.js';

function MoneyDialog({ account, kind, onClose, onDone }) {
  const [amount, setAmount] = useState('');
  const [key] = useState(newIdempotencyKey); // one key per dialog, reused if the user retries
  const { requestPin, pinElement } = usePin();
  const [error, setError] = useState(null);
  const [result, setResult] = useState(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const send = (pin) => api(`/accounts/${account.id}/${kind}`, { method: 'POST', body: { amount }, idempotencyKey: key, pin });
      // Money going out needs the payment PIN; adding virtual funds does not.
      const res = kind === 'withdraw' ? await requestPin({ amount, title: 'Approve withdrawal', onPin: send }) : await send();
      if (!res) return;
      setResult(res);
      onDone();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const status = result?.transaction.status;
  const tone = status === 'COMPLETED' ? 'success' : status === 'FAILED' || status === 'DECLINED' ? 'danger' : 'warning';
  return (
    <Modal title={kind === 'deposit' ? 'Add virtual funds' : 'Withdraw'} onClose={onClose}>
      {pinElement}
      <p className="-mt-2 mb-4 text-sm text-slate-500 tabular">{account.accountNumber}</p>
      {result ? (
        <div className="space-y-4">
          <Notice tone={tone}>{result.message}</Notice>
          {status === 'PENDING_VERIFICATION' && (
            <Link className="block text-sm font-medium text-brand-700" to={`/app/transactions/${result.transaction.id}`}>Enter the code to finish</Link>
          )}
          <Button className="w-full" onClick={onClose}>Done</Button>
        </div>
      ) : (
        <form onSubmit={submit} className="space-y-4">
          <ErrorBanner error={error} />
          <Field label="Amount (INR)" error={error?.fieldErrors?.amount}
                 hint={kind === 'withdraw' ? `Available ${money(account.availableBalance)}` : 'Simulated money, up to 10,00,000 per deposit'}>
            <Input type="number" min="0.01" step="0.01" required value={amount} onChange={(e) => setAmount(e.target.value)} />
          </Field>
          <div className="flex flex-wrap gap-2">
            {(kind === 'deposit' ? [1000, 5000, 25000] : [500, 2000, 5000]).map((v) => (
              <button type="button" key={v} onClick={() => setAmount(String(v))}
                      className="rounded-full border border-slate-200 px-3 py-1 text-xs text-slate-600 hover:bg-slate-50">{money(v)}</button>
            ))}
          </div>
          <Button type="submit" className="w-full" busy={busy}>{kind === 'deposit' ? 'Deposit' : 'Withdraw'}</Button>
        </form>
      )}
    </Modal>
  );
}

function LimitsDialog({ account, onClose }) {
  const { toast } = useFeedback();
  const [limits, setLimits] = useState(null);
  const [form, setForm] = useState({ perTxnLimit: '', dailyLimit: '', monthlyLimit: '' });
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    api(`/accounts/${account.id}/limits`).then((l) => {
      setLimits(l);
      setForm({ perTxnLimit: l.perTxnLimit ?? '', dailyLimit: l.dailyLimit ?? '', monthlyLimit: l.monthlyLimit ?? '' });
    }).catch(setError);
  }, [account.id]);

  const save = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    const body = Object.fromEntries(Object.entries(form).map(([k, v]) => [k, v === '' ? null : Number(v)]));
    try {
      setLimits(await api(`/accounts/${account.id}/limits`, { method: 'PUT', body }));
      toast('Limits updated');
      onClose();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const row = (key, label, bank, used) => (
    <div key={key}>
      <Field label={label} hint={`Bank limit ${money(bank)}. Leave empty to use it.`} error={error?.fieldErrors?.[key]}>
        <Input type="number" min="1" step="0.01" max={bank ?? undefined} placeholder={String(bank ?? '')} value={form[key]}
               onChange={(e) => setForm({ ...form, [key]: e.target.value })} />
      </Field>
      {used !== undefined && (
        <div className="mt-2">
          <div className="mb-1 flex justify-between text-xs text-slate-500"><span>Used</span><span className="tabular">{money(used)}</span></div>
          <Progress value={(Number(used) / Number(form[key] || bank || 1)) * 100} />
        </div>
      )}
    </div>
  );

  return (
    <Modal title="Transaction limits" onClose={onClose}>
      <p className="-mt-2 mb-4 text-sm text-slate-500">Lower limits reduce the damage if someone gets into your account. Checked by the server on every payment.</p>
      <ErrorBanner error={error} />
      {!limits ? <Loading rows={3} /> : (
        <form onSubmit={save} className="space-y-4">
          {row('perTxnLimit', 'Per transaction', limits.bankPerTxnLimit)}
          {row('dailyLimit', 'Per day', limits.bankDailyLimit, limits.usedToday)}
          {row('monthlyLimit', 'Per month', limits.bankMonthlyLimit, limits.usedThisMonth)}
          <Button type="submit" className="w-full" busy={busy}>Save limits</Button>
        </form>
      )}
    </Modal>
  );
}

function StatementDialog({ account, onClose }) {
  const [today] = useState(() => new Date().toISOString().slice(0, 10));
  const [range, setRange] = useState(() => ({ from: new Date(Date.now() - 30 * 864e5).toISOString().slice(0, 10), to: today }));
  const [error, setError] = useState(null);

  const download = async () => {
    setError(null);
    try {
      const res = await api(`/accounts/${account.id}/statement?from=${range.from}&to=${range.to}`, { raw: true });
      const url = URL.createObjectURL(await res.blob());
      const a = document.createElement('a');
      a.href = url;
      a.download = `securepay-${account.accountNumber}-${range.from}-to-${range.to}.csv`;
      a.click();
      URL.revokeObjectURL(url);
      onClose();
    } catch (err) {
      setError(err);
    }
  };

  return (
    <Modal title="Download statement" onClose={onClose}>
      <ErrorBanner error={error} />
      <div className="grid grid-cols-2 gap-3">
        <Field label="From"><Input type="date" value={range.from} max={range.to} onChange={(e) => setRange({ ...range, from: e.target.value })} /></Field>
        <Field label="To"><Input type="date" value={range.to} min={range.from} max={today} onChange={(e) => setRange({ ...range, to: e.target.value })} /></Field>
      </div>
      <Button className="mt-4 w-full" icon="download" onClick={download}>Download CSV</Button>
    </Modal>
  );
}

export default function Accounts() {
  const t = useT();
  const { confirm, toast } = useFeedback();
  const [accounts, setAccounts] = useState(null);
  const [error, setError] = useState(null);
  const [dialog, setDialog] = useState(null);
  const [newType, setNewType] = useState('CURRENT');

  const load = useCallback((quiet) => api('/accounts').then(setAccounts).catch(quiet ? () => {} : setError), []);
  useEffect(() => { load(); }, [load]);
  useLive(['accounts'], load);

  const open = async () => {
    setError(null);
    try {
      const acc = await api('/accounts', { method: 'POST', body: { type: newType } });
      toast(`${newType === 'SAVINGS' ? 'Savings' : 'Current'} account ${acc.accountNumber} opened`);
      load();
    } catch (err) {
      setError(err);
    }
  };

  const freeze = async (a) => {
    const ok = await confirm({
      title: `Freeze ${a.accountNumber}?`, danger: true, confirmLabel: 'Freeze now',
      message: 'Outgoing payments stop immediately. Incoming money still arrives. Only SecurePay support can unfreeze it.',
    });
    if (!ok) return;
    try {
      await api(`/accounts/${a.id}/freeze`, { method: 'POST' });
      toast('Account frozen. Contact support when you want it unfrozen.', 'info');
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  const copy = (text) => navigator.clipboard?.writeText(text).then(() => toast('Account number copied'), () => {});

  if (!accounts) return error ? <ErrorBanner error={error} /> : <Loading />;

  return (
    <>
      <PageHeader icon="wallet" title={t('nav.accounts')} subtitle="Balances are virtual. Held funds are reserved for transactions awaiting a security check."
                  action={
                    <div className="flex gap-2">
                      <Select value={newType} onChange={(e) => setNewType(e.target.value)} aria-label="New account type">
                        <option value="CURRENT">Current</option>
                        <option value="SAVINGS">Savings</option>
                      </Select>
                      <Button onClick={open} icon="plus" className="whitespace-nowrap">Open account</Button>
                    </div>
                  } />
      <ErrorBanner error={error} />
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        {accounts.map((a) => (
          <Card key={a.id}>
            <div className="flex items-start justify-between">
              <div>
                <p className="text-sm font-medium text-slate-500">{a.type === 'SAVINGS' ? 'Savings account' : 'Current account'}</p>
                <button onClick={() => copy(a.accountNumber)} className="group flex items-center gap-1.5 text-lg font-semibold text-slate-900" title="Copy account number">
                  <span className="tabular">{a.accountNumber}</span>
                  <Icon name="copy" className="h-4 w-4 text-slate-400 group-hover:text-slate-600" />
                </button>
              </div>
              <StatusBadge status={a.status} />
            </div>
            <dl className="mt-4 grid grid-cols-3 gap-2 text-sm">
              <div><dt className="text-slate-500">Balance</dt><dd className="tabular font-medium text-slate-900">{money(a.balance)}</dd></div>
              <div><dt className="text-slate-500">Held</dt><dd className="tabular font-medium text-orange-700">{money(a.heldBalance)}</dd></div>
              <div><dt className="text-slate-500">Available</dt><dd className="tabular font-semibold text-brand-800">{money(a.availableBalance)}</dd></div>
            </dl>
            <div className="mt-5 flex flex-wrap gap-2">
              <Button variant="secondary" icon="plus" onClick={() => setDialog({ kind: 'deposit', account: a })} disabled={a.status === 'CLOSED'}>Deposit</Button>
              <Button variant="secondary" icon="arrowUpRight" onClick={() => setDialog({ kind: 'withdraw', account: a })} disabled={a.status !== 'ACTIVE'}>Withdraw</Button>
              <Button variant="secondary" icon="sliders" onClick={() => setDialog({ kind: 'limits', account: a })}>Limits</Button>
              <Button variant="secondary" icon="download" onClick={() => setDialog({ kind: 'statement', account: a })}>Statement</Button>
              {a.status === 'ACTIVE' && <Button variant="ghost" icon="snowflake" className="text-rose-700 hover:bg-rose-50" onClick={() => freeze(a)}>Emergency freeze</Button>}
            </div>
          </Card>
        ))}
      </div>
      {dialog?.kind === 'statement' && <StatementDialog account={dialog.account} onClose={() => setDialog(null)} />}
      {dialog?.kind === 'limits' && <LimitsDialog account={dialog.account} onClose={() => setDialog(null)} />}
      {(dialog?.kind === 'deposit' || dialog?.kind === 'withdraw') && (
        <MoneyDialog account={dialog.account} kind={dialog.kind} onClose={() => setDialog(null)} onDone={load} />
      )}
    </>
  );
}
