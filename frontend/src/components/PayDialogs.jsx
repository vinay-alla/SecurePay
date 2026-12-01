import { useState } from 'react';
import { useFeedback } from '../context/Feedback.jsx';
import { api } from '../services/api.js';
import { Button, ErrorBanner, Field, Input, Modal, Select, Textarea } from './ui.jsx';

// Dialogs shared by the Requests and People screens.

export function NewRequestDialog({ presetFrom = '', onClose, onCreated }) {
  const [form, setForm] = useState({ from: presetFrom, amount: '', note: '' });
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      onCreated(await api('/pay/requests', { method: 'POST', body: { ...form, note: form.note || null } }));
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal title="Request money" onClose={onClose}>
      <form onSubmit={submit} className="space-y-4">
        <ErrorBanner error={error} />
        <Field label="From (Pay ID or mobile number)">
          <Input required value={form.from} onChange={(e) => setForm({ ...form, from: e.target.value })} placeholder="name@securepay" />
        </Field>
        <Field label="Amount (INR)" error={error?.fieldErrors?.amount}>
          <Input type="number" min="1" step="0.01" required value={form.amount} onChange={(e) => setForm({ ...form, amount: e.target.value })} />
        </Field>
        <Field label="What is it for?"><Input maxLength={120} value={form.note} onChange={(e) => setForm({ ...form, note: e.target.value })} placeholder="Dinner, rent share…" /></Field>
        <Button type="submit" className="w-full" busy={busy} icon="send">Send request</Button>
        <p className="text-xs text-slate-500">They will see your verified name and can pay or decline. Requests expire after 7 days.</p>
      </form>
    </Modal>
  );
}

const REASONS = [['SCAM', 'Scam or fraud'], ['FAKE_SELLER', 'Fake seller / did not deliver'], ['IMPERSONATION', 'Pretending to be someone else'],
  ['HARASSMENT', 'Harassment / spam requests'], ['OTHER', 'Something else']];

export function ReportDialog({ person, onClose, onDone }) {
  const { toast } = useFeedback();
  const [reason, setReason] = useState('SCAM');
  const [details, setDetails] = useState('');
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await api(`/pay/contacts/${person.userId}/report`, { method: 'POST', body: { reason, details: details || null } });
      toast(res.message);
      onDone();
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal title={`Report ${person.name}`} onClose={onClose}>
      <form onSubmit={submit} className="space-y-4">
        <p className="-mt-2 text-sm text-slate-600">
          We block them for you, warn other customers before they pay this person, and our fraud team opens a case.
        </p>
        <ErrorBanner error={error} />
        <Field label="What happened?">
          <Select value={reason} onChange={(e) => setReason(e.target.value)}>{REASONS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}</Select>
        </Field>
        <Field label="Details (optional)"><Textarea maxLength={500} value={details} onChange={(e) => setDetails(e.target.value)} /></Field>
        <Button type="submit" variant="danger" className="w-full" busy={busy} icon="flag">Block & report</Button>
        <p className="text-xs text-slate-500">Lost money? Also open the payment and use “Report a problem” so we can try to recover it.</p>
      </form>
    </Modal>
  );
}
