import { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import Avatar from '../../components/Avatar.jsx';
import Icon from '../../components/icons.jsx';
import { usePin } from '../../components/Pin.jsx';
import { Button, Card, Empty, ErrorBanner, Loading, StatusBadge, Tabs } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { api, moneyShort, newIdempotencyKey, timeAgo } from '../../services/api.js';
import { NewRequestDialog, ReportDialog } from '../../components/PayDialogs.jsx';

const statusFor = { PENDING: 'OPEN', PAID: 'COMPLETED', DECLINED: 'DECLINED', CANCELLED: 'CANCELLED', EXPIRED: 'CLOSED' };

function IncomingCard({ r, onPay, onDecline, onReport }) {
  const pending = r.status === 'PENDING';
  const reported = r.otherReportCount > 0;
  return (
    <li className={`rounded-2xl border p-4 ${pending && reported ? 'border-rose-300 bg-rose-50' : 'border-slate-200 bg-surface'}`}>
      <div className="flex items-start gap-3">
        <Avatar name={r.otherName} id={r.otherUserId} danger={reported} />
        <div className="min-w-0 flex-1">
          <p className="font-medium text-slate-900">
            <Link to={`/app/people/${r.otherUserId}`} className="hover:underline">{r.otherName}</Link> requested
          </p>
          <p className="truncate text-xs text-slate-500">{r.otherPayId} · {timeAgo(r.createdAt)}</p>
          {r.note && <p className="mt-1 text-sm text-slate-700">“{r.note}”</p>}
        </div>
        <div className="text-right">
          <p className="tabular text-xl font-bold text-slate-900">{moneyShort(r.amount)}</p>
          <StatusBadge status={statusFor[r.status]} />
        </div>
      </div>
      {pending && (
        <>
          <div className={`mt-3 rounded-xl p-3 text-xs ${reported ? 'bg-rose-100 text-rose-800' : 'bg-amber-50 text-amber-800'}`}>
            <p className="flex items-center gap-1.5 font-semibold"><Icon name="alert" className="h-4 w-4" />
              {reported ? `Reported as a scammer by ${r.otherReportCount} customers` : 'Paying will deduct money from your account'}
            </p>
            <p className="mt-1">
              {reported ? 'Scammers send "prize", "refund" or "verification" requests. Decline unless you are certain.'
                : r.otherIsNew ? 'You have never paid this person. You never need to pay or enter a PIN to receive money.'
                  : 'Only pay if you agreed to this payment.'}
            </p>
          </div>
          <div className="mt-3 flex flex-wrap gap-2">
            <Button onClick={() => onPay(r)} icon="lock">Pay {moneyShort(r.amount)}</Button>
            <Button variant="secondary" onClick={() => onDecline(r)}>Decline</Button>
            <Button variant="ghost" className="text-rose-700 hover:bg-rose-50" icon="flag" onClick={() => onReport(r)}>Block & report</Button>
          </div>
        </>
      )}
    </li>
  );
}

export default function Requests() {
  const [params] = useSearchParams();
  const { toast, confirm } = useFeedback();
  const { requestPin, pinElement } = usePin();
  const [tab, setTab] = useState('incoming');
  const [data, setData] = useState(null);
  const [creating, setCreating] = useState(params.get('new') === '1');
  const [reporting, setReporting] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => api('/pay/requests').then(setData).catch(quiet ? () => {} : setError), []);
  useEffect(() => { load(); }, [load]);
  useLive(['requests'], load);

  const pay = async (r) => {
    const key = newIdempotencyKey();
    try {
      const res = await requestPin({
        amount: r.amount, payee: r.otherName,
        warning: r.otherReportCount > 0 ? `Reported as a scammer by ${r.otherReportCount} customers.` : null,
        onPin: (pin) => api(`/pay/requests/${r.id}/pay`, { method: 'POST', idempotencyKey: key, body: { pin } }),
      });
      if (!res) return;
      const s = res.transaction.status;
      toast(s === 'COMPLETED' ? `Paid ${moneyShort(r.amount)} to ${r.otherName}` : res.message, s === 'COMPLETED' ? 'success' : 'info');
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  const decline = async (r) => {
    if (!(await confirm({ title: `Decline ${r.otherName}'s request?`, message: 'They will be told you declined.', confirmLabel: 'Decline' }))) return;
    await api(`/pay/requests/${r.id}/decline`, { method: 'POST' }).catch((err) => toast(err, 'error'));
    load();
  };

  const cancel = async (r) => {
    await api(`/pay/requests/${r.id}/cancel`, { method: 'POST' }).catch((err) => toast(err, 'error'));
    toast('Request cancelled', 'info');
    load();
  };

  if (!data) return error ? <ErrorBanner error={error} /> : <Loading />;
  const list = tab === 'incoming' ? data.incoming : data.outgoing;

  return (
    <div className="mx-auto max-w-2xl space-y-4">
      {pinElement}
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-slate-900">Requests</h1>
          <p className="mt-1 text-sm text-slate-500">Ask friends to pay you back, and review what others ask of you.</p>
        </div>
        <Button icon="plus" onClick={() => setCreating(true)}>Request money</Button>
      </div>
      <Tabs value={tab} onChange={setTab} tabs={[{ value: 'incoming', label: 'To pay', icon: 'arrowUpRight', count: data.pendingIncoming },
        { value: 'outgoing', label: 'Sent by me', icon: 'arrowDownLeft' }]} />
      {list.length === 0 ? (
        <Card><Empty icon="arrowDownLeft" title={tab === 'incoming' ? 'No requests for you' : 'You have not requested money yet'}>
          {tab === 'outgoing' && 'Split a bill or ask for a refund: they get a notification and can pay in one tap.'}
        </Empty></Card>
      ) : (
        <ul className="space-y-3">
          {tab === 'incoming'
            ? list.map((r) => <IncomingCard key={r.id} r={r} onPay={pay} onDecline={decline} onReport={setReporting} />)
            : list.map((r) => (
              <li key={r.id} className="flex items-center gap-3 rounded-2xl border border-slate-200 bg-surface p-4">
                <Avatar name={r.otherName} id={r.otherUserId} />
                <div className="min-w-0 flex-1">
                  <p className="truncate font-medium text-slate-900">To {r.otherName}</p>
                  <p className="truncate text-xs text-slate-500">{r.note || r.otherPayId} · {timeAgo(r.createdAt)}</p>
                </div>
                <div className="text-right">
                  <p className="tabular font-bold text-slate-900">{moneyShort(r.amount)}</p>
                  <StatusBadge status={statusFor[r.status]} />
                </div>
                {r.status === 'PENDING' && <Button variant="ghost" onClick={() => cancel(r)}>Cancel</Button>}
              </li>
            ))}
        </ul>
      )}
      {creating && (
        <NewRequestDialog onClose={() => setCreating(false)}
                          onCreated={(r) => { setCreating(false); setTab('outgoing'); toast(`Requested ${moneyShort(r.amount)} from ${r.otherName}`); load(); }} />
      )}
      {reporting && (
        <ReportDialog person={{ userId: reporting.otherUserId, name: reporting.otherName }} onClose={() => setReporting(null)}
                      onDone={() => { setReporting(null); load(); }} />
      )}
    </div>
  );
}
