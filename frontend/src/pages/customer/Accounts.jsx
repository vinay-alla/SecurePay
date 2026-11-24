import { useCallback, useEffect, useState } from 'react';
import { Button, Card, ErrorBanner, Field, Input, Loading, Modal, Notice, PageHeader, Select, StatusBadge } from '../../components/ui.jsx';
import { api, money, newIdempotencyKey } from '../../services/api.js';

function MoneyDialog({ account, kind, onClose, onDone }) {
  const [amount, setAmount] = useState('');
  const [key] = useState(newIdempotencyKey); // one key per dialog, reused if the user retries
  const [error, setError] = useState(null);
  const [result, setResult] = useState(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await api(`/accounts/${account.id}/${kind}`, { method: 'POST', body: { amount }, idempotencyKey: key });
      setResult(res);
      onDone();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const tone = result?.transaction.status === 'COMPLETED' ? 'success' : result?.transaction.status === 'FAILED' || result?.transaction.status === 'DECLINED' ? 'danger' : 'warning';
  return (
    <Modal title={`${kind === 'deposit' ? 'Add virtual funds to' : 'Withdraw from'} ${account.accountNumber}`} onClose={onClose}>
      {result ? (
        <div className="space-y-4">
          <Notice tone={tone}>{result.message}</Notice>
          {result.transaction.status === 'PENDING_VERIFICATION' && (
            <p className="text-sm text-slate-600">Open the transaction from Transactions to enter the code.</p>
          )}
          <Button className="w-full" onClick={onClose}>Done</Button>
        </div>
      ) : (
        <form onSubmit={submit} className="space-y-4">
          <ErrorBanner error={error} />
          <Field label="Amount (INR)" error={error?.fieldErrors?.amount}
                 hint={kind === 'withdraw' ? `Available ${money(account.availableBalance)}` : 'Simulated money, up to 10,00,000 per deposit'}>
            <Input type="number" min="0.01" step="0.01" required autoFocus value={amount} onChange={(e) => setAmount(e.target.value)} />
          </Field>
          <Button type="submit" className="w-full" disabled={busy}>{busy ? 'Processing...' : kind === 'deposit' ? 'Deposit' : 'Withdraw'}</Button>
        </form>
      )}
    </Modal>
  );
}

function StatementDialog({ account, onClose }) {
  const today = new Date().toISOString().slice(0, 10);
  const monthAgo = new Date(Date.now() - 30 * 864e5).toISOString().slice(0, 10);
  const [range, setRange] = useState({ from: monthAgo, to: today });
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
    <Modal title="Download statement (CSV)" onClose={onClose}>
      <ErrorBanner error={error} />
      <div className="grid grid-cols-2 gap-3">
        <Field label="From"><Input type="date" value={range.from} max={range.to} onChange={(e) => setRange({ ...range, from: e.target.value })} /></Field>
        <Field label="To"><Input type="date" value={range.to} min={range.from} max={today} onChange={(e) => setRange({ ...range, to: e.target.value })} /></Field>
      </div>
      <Button className="mt-4 w-full" onClick={download}>Download</Button>
    </Modal>
  );
}

export default function Accounts() {
  const [accounts, setAccounts] = useState(null);
  const [error, setError] = useState(null);
  const [dialog, setDialog] = useState(null);
  const [newType, setNewType] = useState('CURRENT');

  const load = useCallback(() => api('/accounts').then(setAccounts).catch(setError), []);
  useEffect(() => { load(); }, [load]);

  const open = async () => {
    setError(null);
    try {
      await api('/accounts', { method: 'POST', body: { type: newType } });
      load();
    } catch (err) {
      setError(err);
    }
  };

  const freeze = async (a) => {
    if (!window.confirm(`Freeze ${a.accountNumber}? Outgoing payments stop immediately and only SecurePay support can unfreeze it.`)) return;
    try {
      await api(`/accounts/${a.id}/freeze`, { method: 'POST' });
      load();
    } catch (err) {
      setError(err);
    }
  };

  if (!accounts) return error ? <ErrorBanner error={error} /> : <Loading />;

  return (
    <>
      <PageHeader title="Accounts" subtitle="Balances are virtual. Held funds are reserved for transactions awaiting a security check."
                  action={
                    <div className="flex gap-2">
                      <Select value={newType} onChange={(e) => setNewType(e.target.value)}>
                        <option value="CURRENT">Current</option>
                        <option value="SAVINGS">Savings</option>
                      </Select>
                      <Button onClick={open} className="whitespace-nowrap">Open account</Button>
                    </div>
                  } />
      <ErrorBanner error={error} />
      <div className="grid gap-4 md:grid-cols-2">
        {accounts.map((a) => (
          <Card key={a.id}>
            <div className="flex items-start justify-between">
              <div>
                <p className="text-sm font-medium text-slate-500">{a.type === 'SAVINGS' ? 'Savings account' : 'Current account'}</p>
                <p className="tabular text-lg font-semibold text-slate-900">{a.accountNumber}</p>
              </div>
              <StatusBadge status={a.status} />
            </div>
            <dl className="mt-4 grid grid-cols-3 gap-2 text-sm">
              <div><dt className="text-slate-500">Balance</dt><dd className="tabular font-medium">{money(a.balance)}</dd></div>
              <div><dt className="text-slate-500">Held</dt><dd className="tabular font-medium text-orange-700">{money(a.heldBalance)}</dd></div>
              <div><dt className="text-slate-500">Available</dt><dd className="tabular font-semibold text-brand-800">{money(a.availableBalance)}</dd></div>
            </dl>
            <div className="mt-5 flex flex-wrap gap-2">
              <Button variant="secondary" onClick={() => setDialog({ kind: 'deposit', account: a })} disabled={a.status === 'CLOSED'}>Deposit</Button>
              <Button variant="secondary" onClick={() => setDialog({ kind: 'withdraw', account: a })} disabled={a.status !== 'ACTIVE'}>Withdraw</Button>
              <Button variant="secondary" onClick={() => setDialog({ kind: 'statement', account: a })}>Statement</Button>
              {a.status === 'ACTIVE' && <Button variant="ghost" className="text-rose-700 hover:bg-rose-50" onClick={() => freeze(a)}>Emergency freeze</Button>}
            </div>
          </Card>
        ))}
      </div>
      {dialog?.kind === 'statement' && <StatementDialog account={dialog.account} onClose={() => setDialog(null)} />}
      {(dialog?.kind === 'deposit' || dialog?.kind === 'withdraw') && (
        <MoneyDialog account={dialog.account} kind={dialog.kind} onClose={() => setDialog(null)} onDone={load} />
      )}
    </>
  );
}
