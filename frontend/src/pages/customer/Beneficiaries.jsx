import { useCallback, useEffect, useState } from 'react';
import { Button, Card, Empty, ErrorBanner, Field, Input, Loading, PageHeader } from '../../components/ui.jsx';
import { api, dateTime } from '../../services/api.js';
import { useFeedback } from '../../context/Feedback.jsx';

export default function Beneficiaries() {
  const [list, setList] = useState(null);
  const [form, setForm] = useState({ accountNumber: '', nickname: '' });
  const [error, setError] = useState(null);
  const { confirm, toast } = useFeedback();

  const load = useCallback(() => api('/beneficiaries').then(setList).catch(setError), []);
  useEffect(() => { load(); }, [load]);

  const add = async (e) => {
    e.preventDefault();
    setError(null);
    try {
      await api('/beneficiaries', { method: 'POST', body: form });
      toast(`${form.nickname} added`);
      setForm({ accountNumber: '', nickname: '' });
      load();
    } catch (err) {
      setError(err);
    }
  };

  const remove = async (b) => {
    const ok = await confirm({ title: `Remove ${b.nickname}?`, message: 'You can add them again later.', confirmLabel: 'Remove', danger: true });
    if (!ok) return;
    try {
      await api(`/beneficiaries/${b.id}`, { method: 'DELETE' });
      toast(`${b.nickname} removed`);
    } catch (err) {
      setError(err);
    }
    load();
  };

  return (
    <>
      <PageHeader icon="users" title="Beneficiaries" subtitle="People you pay often. Large first payments to someone new are checked more carefully." />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card title="Add beneficiary">
          <ErrorBanner error={error} />
          <form onSubmit={add} className="space-y-4">
            <Field label="Account number" error={error?.fieldErrors?.accountNumber}>
              <Input required value={form.accountNumber} onChange={(e) => setForm({ ...form, accountNumber: e.target.value })} placeholder="SP0123456789" />
            </Field>
            <Field label="Nickname" error={error?.fieldErrors?.nickname}>
              <Input required maxLength={80} value={form.nickname} onChange={(e) => setForm({ ...form, nickname: e.target.value })} />
            </Field>
            <Button type="submit">Add</Button>
          </form>
        </Card>
        <Card title="Saved" className="lg:col-span-2">
          {!list ? <Loading /> : list.length === 0 ? <Empty>No beneficiaries yet.</Empty> : (
            <ul className="divide-y divide-slate-100">
              {list.map((b) => (
                <li key={b.id} className="flex items-center justify-between py-3">
                  <div>
                    <p className="font-medium text-slate-900">{b.nickname}</p>
                    <p className="tabular text-xs text-slate-500">{b.accountNumber} &middot; {b.holderName} &middot; added {dateTime(b.createdAt)}</p>
                  </div>
                  <Button variant="ghost" className="text-rose-700 hover:bg-rose-50" onClick={() => remove(b)}>Remove</Button>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </>
  );
}
