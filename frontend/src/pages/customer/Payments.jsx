import { useEffect, useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import Icon from '../../components/icons.jsx';
import PaymentResult from '../../components/PaymentResult.jsx';
import { usePin } from '../../components/Pin.jsx';
import { Button, Card, ErrorBanner, Field, Input, Loading, Notice, PageHeader, Select, Tabs } from '../../components/ui.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, money, newIdempotencyKey } from '../../services/api.js';

const categoryIcon = {
  UTILITIES: 'receipt', FOOD: 'sparkles', SHOPPING: 'card', TRANSPORT: 'send', ENTERTAINMENT: 'play',
  HEALTHCARE: 'heartPulse', EDUCATION: 'scroll',
};

export default function Payments() {
  const t = useT();
  const [tab, setTab] = useState('bills');
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [selected, setSelected] = useState(null);
  const [form, setForm] = useState({ fromAccountId: '', cardId: '', consumerNumber: '', amount: '', description: '' });
  const [idemKey, setIdemKey] = useState(newIdempotencyKey);
  const [result, setResult] = useState(null);
  const [busy, setBusy] = useState(false);

  const { requestPin, pinElement } = usePin();
  const [params] = useSearchParams();

  useEffect(() => {
    Promise.all([api('/payments/merchants'), api('/accounts'), api('/cards')])
      .then(([merchants, accounts, cards]) => {
        setData({ merchants, accounts, cards: cards.filter((c) => c.status === 'ACTIVE') });
        const first = accounts.find((a) => a.status === 'ACTIVE');
        if (first) setForm((f) => ({ ...f, fromAccountId: String(first.id) }));
        // "Recharge" shortcut from Home: open the mobile operator straight away.
        if (params.get('biller') === 'mobile') setSelected(merchants.find((m) => /mobile/i.test(m.name)) || null);
      })
      .catch(setError);
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const list = useMemo(() => (data?.merchants || []).filter((m) => (tab === 'bills' ? m.category === 'UTILITIES' : m.category !== 'UTILITIES')), [data, tab]);

  const set = (k) => (e) => {
    setForm({ ...form, [k]: e.target.value });
    setIdemKey(newIdempotencyKey());
  };

  const pick = (m) => {
    setSelected(m);
    setError(null);
    setIdemKey(newIdempotencyKey());
  };

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const send = (pin) => (tab === 'bills'
        ? api('/payments/bill', { method: 'POST', idempotencyKey: idemKey, pin, body: {
            fromAccountId: Number(form.fromAccountId), billerAccountNumber: selected.accountNumber,
            consumerNumber: form.consumerNumber, amount: form.amount } })
        : api('/payments/merchant', { method: 'POST', idempotencyKey: idemKey, pin, body: {
            merchantAccountNumber: selected.accountNumber, amount: form.amount,
            cardId: form.cardId ? Number(form.cardId) : null,
            fromAccountId: form.cardId ? null : Number(form.fromAccountId),
            description: form.description || undefined } }));
      const res = await requestPin({ amount: form.amount, payee: selected.name, onPin: send });
      if (res) setResult(res);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const reset = () => {
    setResult(null);
    setSelected(null);
    setIdemKey(newIdempotencyKey());
    setForm((f) => ({ ...f, consumerNumber: '', amount: '', description: '' }));
  };

  const card = data?.cards.find((c) => String(c.id) === form.cardId);
  const cardBlockedAbroad = tab === 'shops' && selected?.international && card && !card.internationalEnabled;

  if (!data) return error ? <ErrorBanner error={error} /> : <Loading />;
  if (result) return (<><PageHeader icon="receipt" title="Payment result" /><PaymentResult result={result} onUpdate={setResult} onNew={reset} /></>);

  return (
    <>
      {pinElement}
      <PageHeader icon="receipt" title={t('nav.payments')} subtitle="Verified billers and merchants only. Payments to them skip the new-recipient check."
                  action={<Tabs value={tab} onChange={(v) => { setTab(v); setSelected(null); }}
                                tabs={[{ value: 'bills', label: 'Bills', icon: 'receipt' }, { value: 'shops', label: 'Shops & services', icon: 'card' }]} />} />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-5">
        <Card className="lg:col-span-2" title={tab === 'bills' ? 'Choose a biller' : 'Choose a merchant'}>
          <ul className="space-y-1" role="listbox" aria-label="Merchants">
            {list.map((m) => (
              <li key={m.accountNumber}>
                <button role="option" aria-selected={selected?.accountNumber === m.accountNumber} onClick={() => pick(m)}
                        className={`flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-left transition ${selected?.accountNumber === m.accountNumber ? 'bg-brand-50 ring-1 ring-brand-200' : 'hover:bg-slate-50'}`}>
                  <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-slate-100 text-slate-600">
                    <Icon name={categoryIcon[m.category] || 'card'} className="h-4 w-4" />
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-sm font-medium text-slate-900">{m.name}</span>
                    <span className="block text-xs capitalize text-slate-500">{m.category.toLowerCase()}{m.international && <> · <span className="normal-case">outside India ({m.country})</span></>}</span>
                  </span>
                  <Icon name="shieldCheck" className="h-4 w-4 text-emerald-600" title="Verified" />
                </button>
              </li>
            ))}
          </ul>
        </Card>
        <Card className="lg:col-span-3" title={selected ? `Pay ${selected.name}` : 'Payment details'}>
          {!selected ? (
            <p className="py-10 text-center text-sm text-slate-500">Select {tab === 'bills' ? 'a biller' : 'a merchant'} to continue.</p>
          ) : (
            <form onSubmit={submit} className="space-y-4">
              <ErrorBanner error={error} />
              {tab === 'shops' && data.cards.length > 0 && (
                <Field label="Pay with">
                  <Select value={form.cardId} onChange={set('cardId')}>
                    <option value="">Bank account</option>
                    {data.cards.map((c) => <option key={c.id} value={c.id}>{c.network} card •• {c.last4} (limit {money(c.perTxnLimit)})</option>)}
                  </Select>
                </Field>
              )}
              {cardBlockedAbroad && (
                <Notice tone="warning">International use is off for this card, so this payment will be declined. <Link className="font-medium underline" to="/app/cards">Turn it on under Cards</Link></Notice>
              )}
              {!form.cardId && (
                <Field label="From account">
                  <Select value={form.fromAccountId} onChange={set('fromAccountId')} required>
                    {data.accounts.map((a) => (
                      <option key={a.id} value={a.id} disabled={a.status !== 'ACTIVE'}>{a.accountNumber} · {money(a.availableBalance)}</option>
                    ))}
                  </Select>
                </Field>
              )}
              {tab === 'bills' && (
                <Field label="Consumer / account number with the biller" error={error?.fieldErrors?.consumerNumber} hint="Printed on your bill, e.g. ELEC-458812">
                  <Input required maxLength={40} value={form.consumerNumber} onChange={set('consumerNumber')} />
                </Field>
              )}
              <Field label="Amount (INR)" error={error?.fieldErrors?.amount}>
                <Input type="number" min="0.01" step="0.01" required value={form.amount} onChange={set('amount')} />
              </Field>
              {tab === 'shops' && (
                <Field label="Note (optional)"><Input maxLength={255} value={form.description} onChange={set('description')} /></Field>
              )}
              <Button type="submit" busy={busy} icon="shieldCheck">Pay {form.amount ? money(form.amount) : ''}</Button>
            </form>
          )}
        </Card>
      </div>
    </>
  );
}
