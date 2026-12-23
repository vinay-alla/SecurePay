import { useCallback, useEffect, useState } from 'react';
import Icon from '../../components/icons.jsx';
import { Button, Card, Empty, ErrorBanner, Field, Input, Loading, Modal, PageHeader, Select, StatusBadge } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, CATEGORIES, dateTime, money } from '../../services/api.js';

const frequencyText = { ONCE: 'One-off', DAILY: 'Every day', WEEKLY: 'Every week', MONTHLY: 'Every month' };
/** Today's date in India, where the bank's day starts (the UTC date is still yesterday until 5:30 AM). */
const today = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });

/** A month without the chosen day uses its last day, so say so when that can happen. */
const howOften = (s) => {
  if (s.frequency !== 'MONTHLY' || !(s.dayOfMonth > 28)) return frequencyText[s.frequency];
  return `Every month on day ${s.dayOfMonth} (or the last day of shorter months)`;
};

function NewSchedule({ accounts, beneficiaries, onClose, onCreated }) {
  const [form, setForm] = useState({
    fromAccountId: String(accounts.find((a) => a.status === 'ACTIVE')?.id || ''), toAccountNumber: '', amount: '',
    category: 'RENT', description: '', frequency: 'MONTHLY', startDate: today(), endDate: '',
  });
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const set = (k) => (e) => setForm({ ...form, [k]: e.target.value });

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api('/schedules', { method: 'POST', body: { ...form, fromAccountId: Number(form.fromAccountId), endDate: form.endDate || null,
        description: form.description || null } });
      onCreated();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal title="Schedule a transfer" onClose={onClose} wide>
      <form onSubmit={submit} className="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div className="sm:col-span-2"><ErrorBanner error={error} /></div>
        <Field label="From">
          <Select value={form.fromAccountId} onChange={set('fromAccountId')} required>
            {accounts.map((a) => <option key={a.id} value={a.id} disabled={a.status !== 'ACTIVE'}>{a.accountNumber} · {money(a.availableBalance)}</option>)}
          </Select>
        </Field>
        <Field label="To account number">
          <Input required value={form.toAccountNumber} onChange={set('toAccountNumber')} list="sched-recipients" placeholder="SP0123456789" />
          <datalist id="sched-recipients">{beneficiaries.map((b) => <option key={b.id} value={b.accountNumber}>{b.nickname}</option>)}</datalist>
        </Field>
        <Field label="Amount (INR)" error={error?.fieldErrors?.amount}><Input type="number" min="0.01" step="0.01" required value={form.amount} onChange={set('amount')} /></Field>
        <Field label="Category">
          <Select value={form.category} onChange={set('category')}>{CATEGORIES.map((c) => <option key={c} value={c}>{c.charAt(0) + c.slice(1).toLowerCase()}</option>)}</Select>
        </Field>
        <Field label="How often">
          <Select value={form.frequency} onChange={set('frequency')}>{Object.entries(frequencyText).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</Select>
        </Field>
        <Field label="First payment on" hint="Runs at 9:00 AM (or within a minute if today)."><Input type="date" min={today()} required value={form.startDate} onChange={set('startDate')} /></Field>
        {form.frequency !== 'ONCE' && (
          <Field label="End date (optional)"><Input type="date" min={form.startDate} value={form.endDate} onChange={set('endDate')} /></Field>
        )}
        <Field label="Note (optional)"><Input maxLength={255} value={form.description} onChange={set('description')} /></Field>
        <div className="sm:col-span-2">
          <p className="mb-3 text-xs text-slate-500">Each run goes through the full security pipeline. If a run needs a one-time code, you will be notified to verify it.</p>
          <Button type="submit" busy={busy} icon="calendar">Create schedule</Button>
        </div>
      </form>
    </Modal>
  );
}

export default function Schedules() {
  const t = useT();
  const { toast, confirm } = useFeedback();
  const [items, setItems] = useState(null);
  const [accounts, setAccounts] = useState([]);
  const [beneficiaries, setBeneficiaries] = useState([]);
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState(null);

  const load = useCallback(() => api('/schedules').then(setItems).catch(setError), []);
  useEffect(() => {
    load();
    api('/accounts').then(setAccounts).catch(() => {});
    api('/beneficiaries').then(setBeneficiaries).catch(() => {});
  }, [load]);

  const setStatus = async (s, status) => {
    if (status === 'CANCELLED') {
      const ok = await confirm({ title: 'Cancel this schedule?', message: 'No further payments will be made.', confirmLabel: 'Cancel schedule', danger: true });
      if (!ok) return;
    }
    try {
      await api(`/schedules/${s.id}?status=${status}`, { method: 'PATCH' });
      toast(status === 'PAUSED' ? 'Schedule paused' : status === 'ACTIVE' ? 'Schedule resumed' : 'Schedule cancelled');
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  if (!items) return error ? <ErrorBanner error={error} /> : <Loading />;
  const live = items.filter((s) => s.status === 'ACTIVE' || s.status === 'PAUSED');
  const ended = items.filter((s) => s.status !== 'ACTIVE' && s.status !== 'PAUSED');

  const row = (s) => (
    <li key={s.id} className="flex flex-wrap items-center gap-4 py-4">
      <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-emerald-50 text-emerald-700"><Icon name="calendar" /></span>
      <div className="min-w-0 flex-1">
        <p className="font-medium text-slate-900">{money(s.amount)} to {s.toName || s.toAccountNumber}</p>
        <p className="text-xs text-slate-500">
          {howOften(s)} · from <span className="tabular">{s.fromAccountNumber}</span>
          {s.status === 'ACTIVE' && <> · next {dateTime(s.nextRunAt)}</>}
          {s.endDate && <> · until {s.endDate}</>}
        </p>
        {s.lastStatus && <p className="mt-0.5 text-xs text-slate-500">Last run {dateTime(s.lastRunAt)}: <StatusBadge status={s.lastStatus} /> {s.lastMessage}</p>}
      </div>
      <StatusBadge status={s.status} />
      {s.status === 'ACTIVE' && <Button variant="secondary" icon="pause" onClick={() => setStatus(s, 'PAUSED')}>Pause</Button>}
      {s.status === 'PAUSED' && <Button variant="secondary" icon="play" onClick={() => setStatus(s, 'ACTIVE')}>Resume</Button>}
      {(s.status === 'ACTIVE' || s.status === 'PAUSED') && <Button variant="ghost" className="text-rose-700 hover:bg-rose-50" onClick={() => setStatus(s, 'CANCELLED')}>Cancel</Button>}
    </li>
  );

  return (
    <>
      <PageHeader icon="calendar" title={t('nav.schedules')} subtitle="Future-dated and recurring transfers, such as rent or SIPs."
                  action={<Button icon="plus" onClick={() => setCreating(true)}>New schedule</Button>} />
      <Card title="Active">
        {live.length === 0 ? <Empty icon="calendar" title="Nothing scheduled" action={<Button icon="plus" onClick={() => setCreating(true)}>Schedule a transfer</Button>} /> : (
          <ul className="divide-y divide-slate-100">{live.map(row)}</ul>
        )}
      </Card>
      {ended.length > 0 && <Card title="Finished" className="mt-4"><ul className="divide-y divide-slate-100">{ended.map(row)}</ul></Card>}
      {creating && (
        <NewSchedule accounts={accounts} beneficiaries={beneficiaries} onClose={() => setCreating(false)}
                     onCreated={() => { setCreating(false); toast('Schedule created'); load(); }} />
      )}
    </>
  );
}
