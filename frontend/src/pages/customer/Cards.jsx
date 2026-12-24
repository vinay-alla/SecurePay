import { useCallback, useEffect, useState } from 'react';
import Icon from '../../components/icons.jsx';
import { Button, Card, Empty, ErrorBanner, Field, Input, Loading, Modal, PageHeader, Select, StatusBadge, Toggle } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, money } from '../../services/api.js';

const gradients = {
  VISA: 'from-[#1e1b4b] via-[#0f172a] to-black',
  RUPAY: 'from-[#0e7490] via-[#083344] to-[#020617]',
  MASTERCARD: 'from-orange-600 via-rose-700 to-[#0f172a]',
};

function CardFace({ card }) {
  const inactive = card.status !== 'ACTIVE';
  return (
    <div className={`relative aspect-[1.586] w-full max-w-sm overflow-hidden rounded-2xl bg-gradient-to-br p-5 text-white shadow-xl ${gradients[card.network] || gradients.RUPAY} ${inactive ? 'opacity-60 grayscale' : ''}`}>
      <div className="absolute -right-12 -top-12 h-40 w-40 rounded-full bg-white/10" />
      <div className="flex items-start justify-between">
        <span className="text-sm font-semibold tracking-wide">SecurePay</span>
        <span className="text-sm font-bold italic">{card.network}</span>
      </div>
      <div className="mt-5 h-8 w-11 rounded-md bg-gradient-to-br from-amber-200 to-amber-400" />
      <p className="tabular mt-4 text-lg tracking-[0.2em]">{card.maskedNumber}</p>
      <div className="mt-3 flex justify-between text-xs uppercase">
        <span className="truncate">{card.holderName}</span>
        <span>exp {card.expiry}</span>
      </div>
      {inactive && (
        <span className="absolute inset-0 flex items-center justify-center bg-slate-900/40 text-sm font-semibold uppercase tracking-widest">
          <Icon name={card.status === 'FROZEN' ? 'snowflake' : 'x'} className="mr-2 h-5 w-5" /> {card.status}
        </span>
      )}
    </div>
  );
}

export default function Cards() {
  const t = useT();
  const { toast, confirm } = useFeedback();
  const [cards, setCards] = useState(null);
  const [accounts, setAccounts] = useState([]);
  const [creating, setCreating] = useState(false);
  const [busy, setBusy] = useState(false);
  const [form, setForm] = useState({ accountId: '', network: 'RUPAY' });
  const [limitDraft, setLimitDraft] = useState({});
  const [error, setError] = useState(null);

  const load = useCallback(() => api('/cards').then(setCards).catch(setError), []);
  useEffect(() => {
    load();
    api('/accounts').then((a) => {
      setAccounts(a);
      if (a[0]) setForm((f) => ({ ...f, accountId: String(a[0].id) }));
    }).catch(setError);
  }, [load]);

  const update = async (card, body, message) => {
    try {
      await api(`/cards/${card.id}`, { method: 'PATCH', body });
      toast(message);
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  const create = async (e) => {
    e.preventDefault();
    setError(null);
    setBusy(true); // a second click must not make a second card
    try {
      await api('/cards', { method: 'POST', body: { accountId: Number(form.accountId), network: form.network } });
      toast('Virtual card created');
      setCreating(false);
      load();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  const cancel = async (card) => {
    const ok = await confirm({ title: `Cancel card ending ${card.last4}?`, danger: true, confirmLabel: 'Cancel card',
      message: 'This cannot be undone. You can create a new card afterwards.' });
    if (ok) update(card, { status: 'CANCELLED' }, 'Card cancelled');
  };

  if (!cards) return error ? <ErrorBanner error={error} /> : <Loading />;
  const visible = cards.filter((c) => c.status !== 'CANCELLED');

  return (
    <>
      <PageHeader icon="card" title={t('nav.cards')} subtitle="Virtual debit cards for online shopping. Freeze them instantly if something looks wrong."
                  action={<Button icon="plus" onClick={() => setCreating(true)}>New card</Button>} />
      {visible.length === 0 ? (
        <Card><Empty icon="card" title="No cards yet" action={<Button icon="plus" onClick={() => setCreating(true)}>Create a virtual card</Button>}>
          Cards are linked to one of your accounts and have their own limit and controls.
        </Empty></Card>
      ) : (
        <div className="space-y-4">
          {visible.map((c) => (
            <Card key={c.id}>
              <div className="grid grid-cols-1 gap-6 md:grid-cols-2">
                <CardFace card={c} />
                <div className="space-y-4">
                  <div className="flex items-center justify-between">
                    <p className="text-sm text-slate-500">Linked to <span className="tabular font-medium text-slate-800">{c.accountNumber}</span></p>
                    <StatusBadge status={c.status} />
                  </div>
                  <Toggle label="Freeze card" description="Blocks every payment until you unfreeze it."
                          checked={c.status === 'FROZEN'} onChange={(v) => update(c, { status: v ? 'FROZEN' : 'ACTIVE' }, v ? 'Card frozen' : 'Card unfrozen')} />
                  <Toggle label="Online payments" checked={c.onlineEnabled} disabled={c.status !== 'ACTIVE'}
                          onChange={(v) => update(c, { onlineEnabled: v }, v ? 'Online payments on' : 'Online payments off')} />
                  <Toggle label="International use" description="Needed to pay merchants outside India. Off by default for your safety."
                          checked={c.internationalEnabled} disabled={c.status !== 'ACTIVE'}
                          onChange={(v) => update(c, { internationalEnabled: v }, v ? 'International use on' : 'International use off')} />
                  <form className="flex items-end gap-2" onSubmit={(e) => {
                    e.preventDefault();
                    if (limitDraft[c.id]) update(c, { perTxnLimit: Number(limitDraft[c.id]) }, 'Card limit updated');
                  }}>
                    <div className="flex-1">
                      <Field label={`Per-payment limit (now ${money(c.perTxnLimit)})`}>
                        <Input type="number" min="1" max="200000" step="0.01" placeholder="New limit" value={limitDraft[c.id] || ''}
                               onChange={(e) => setLimitDraft({ ...limitDraft, [c.id]: e.target.value })} />
                      </Field>
                    </div>
                    <Button type="submit" variant="secondary" disabled={!limitDraft[c.id]}>Set</Button>
                  </form>
                  <Button variant="ghost" icon="trash" className="text-rose-700 hover:bg-rose-50" onClick={() => cancel(c)}>Cancel card</Button>
                </div>
              </div>
            </Card>
          ))}
        </div>
      )}
      {creating && (
        <Modal title="New virtual card" onClose={() => setCreating(false)}>
          <form onSubmit={create} className="space-y-4">
            <ErrorBanner error={error} />
            <Field label="Linked account">
              <Select value={form.accountId} onChange={(e) => setForm({ ...form, accountId: e.target.value })}>
                {accounts.filter((a) => a.status === 'ACTIVE').map((a) => <option key={a.id} value={a.id}>{a.accountNumber} · {money(a.availableBalance)}</option>)}
              </Select>
            </Field>
            <Field label="Network">
              <Select value={form.network} onChange={(e) => setForm({ ...form, network: e.target.value })}>
                <option value="RUPAY">RuPay</option><option value="VISA">Visa</option><option value="MASTERCARD">Mastercard</option>
              </Select>
            </Field>
            <p className="text-xs text-slate-500">New cards start with a 25,000 per-payment limit, online on and international off. A brand-new card used online gets a few extra risk points for 24 hours.</p>
            <Button type="submit" className="w-full" busy={busy}>Create card</Button>
          </form>
        </Modal>
      )}
    </>
  );
}
