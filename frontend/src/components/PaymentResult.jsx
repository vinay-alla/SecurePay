import { Link } from 'react-router-dom';
import { money } from '../services/api.js';
import OtpForm from './OtpForm.jsx';
import RiskPanel from './RiskPanel.jsx';
import { Button, Card, Notice, StatusBadge } from './ui.jsx';

const tones = { COMPLETED: 'success', PENDING_VERIFICATION: 'warning', HELD: 'warning', DECLINED: 'danger', FAILED: 'danger' };

/** Shared result screen for every kind of payment: status, message, OTP step and the risk explanation. */
export default function PaymentResult({ result, onUpdate, onNew, newLabel = 'New payment' }) {
  const t = result.transaction;
  return (
    <div className="grid grid-cols-1 gap-4 lg:grid-cols-2 animate-slide">
      <Card>
        <div className="flex items-center justify-between">
          <p className="tabular text-3xl font-semibold text-slate-900">{money(t.amount)}</p>
          <StatusBadge status={t.status} />
        </div>
        <p className="mt-1 text-sm text-slate-500">to {t.toName} &middot; <span className="tabular">{t.toAccountNumber}</span></p>
        <div className="mt-4"><Notice tone={tones[t.status] || 'info'}>{result.message}</Notice></div>
        {result.replayed && <p className="mt-2 text-xs text-slate-500">This was a repeated submission; the original result is shown.</p>}
        {t.status === 'PENDING_VERIFICATION' && (
          <div className="mt-4">
            <OtpForm transactionId={t.id} demoOtp={result.demoOtp}
                     onResult={(r) => onUpdate({ ...r, demoOtp: r.transaction.status === 'PENDING_VERIFICATION' ? result.demoOtp : null })} />
          </div>
        )}
        <div className="mt-5 flex flex-wrap gap-2">
          <Button onClick={onNew}>{newLabel}</Button>
          <Link to={`/app/transactions/${t.id}`} className="inline-flex items-center rounded-lg border border-slate-300 bg-surface px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50">Details</Link>
        </div>
      </Card>
      <Card title="Why this decision?">
        {result.risk ? <RiskPanel risk={result.risk} /> : (
          <p className="text-sm text-slate-600">This payment failed a mandatory check before any risk scoring. Mandatory checks (frozen account or card, insufficient funds, limits) can never be overridden.</p>
        )}
      </Card>
    </div>
  );
}
