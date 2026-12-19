import { useCallback, useEffect, useState } from 'react';
import RiskPanel from '../../components/RiskPanel.jsx';
import { Button, Card, Empty, ErrorBanner, Input, Loading, Notice, PageHeader } from '../../components/ui.jsx';
import { useLive } from '../../context/Live.jsx';
import { api, dateTime, money } from '../../services/api.js';

function ReviewCard({ txn, onDecided }) {
  const [detail, setDetail] = useState(null);
  const [note, setNote] = useState('');
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    api(`/admin/transactions/${txn.id}`).then(setDetail).catch(setError);
  }, [txn.id]);

  const decide = async (approve) => {
    setBusy(true);
    setError(null);
    try {
      const res = await api(`/admin/transactions/${txn.id}/review`, { method: 'POST', body: { approve, note } });
      onDecided(res.message);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card>
      <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
        <div>
          <p className="tabular text-2xl font-semibold">{money(txn.amount)}</p>
          <p className="mt-1 text-sm text-slate-600">
            {txn.fromName} ({txn.fromAccountNumber}) &rarr; {txn.toName} ({txn.toAccountNumber})
          </p>
          <dl className="mt-3 space-y-1 text-sm wrap-anywhere">
            <div className="flex gap-2"><dt className="w-28 shrink-0 text-slate-500">Reference</dt><dd className="tabular">{txn.reference}</dd></div>
            <div className="flex gap-2"><dt className="w-28 shrink-0 text-slate-500">Initiated by</dt><dd>{txn.initiatedBy}</dd></div>
            <div className="flex gap-2"><dt className="w-28 shrink-0 text-slate-500">Submitted</dt><dd>{dateTime(txn.createdAt)}</dd></div>
            <div className="flex gap-2"><dt className="w-28 shrink-0 text-slate-500">Type</dt><dd>{txn.type} &middot; {txn.category}</dd></div>
            <div className="flex gap-2"><dt className="w-28 shrink-0 text-slate-500">Note</dt><dd>{txn.description}</dd></div>
          </dl>
          <ErrorBanner error={error} />
          <div className="mt-4 space-y-2">
            <Input placeholder="Investigation note (saved in the audit log)" maxLength={255} value={note} onChange={(e) => setNote(e.target.value)} />
            <div className="flex gap-2">
              <Button disabled={busy} onClick={() => decide(true)}>Approve &amp; release</Button>
              <Button variant="danger" disabled={busy} onClick={() => decide(false)}>Reject</Button>
            </div>
          </div>
        </div>
        <div>{detail ? <RiskPanel risk={detail.risk} /> : <Loading />}</div>
      </div>
    </Card>
  );
}

export default function ReviewQueue() {
  const [items, setItems] = useState(null);
  const [message, setMessage] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => api('/admin/transactions?status=HELD&size=50').then((r) => setItems(r.items)).catch(quiet ? () => {} : setError), []);
  useEffect(() => { load(); }, [load]);
  useLive(['transactions'], load);

  return (
    <>
      <PageHeader title="Review queue" subtitle="High-risk transactions are held here, with funds reserved, until an analyst decides. Oldest first." />
      <ErrorBanner error={error} />
      {message && <div className="mb-4"><Notice tone="success">{message}</Notice></div>}
      {!items ? <Loading /> : items.length === 0 ? <Card><Empty>Nothing waiting for review.</Empty></Card> : (
        <div className="space-y-4">
          {items.map((t) => (
            <ReviewCard key={t.id} txn={t} onDecided={(m) => { setMessage(`${t.reference}: ${m}`); load(); }} />
          ))}
        </div>
      )}
    </>
  );
}
