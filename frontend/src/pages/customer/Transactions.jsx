import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import OtpForm from '../../components/OtpForm.jsx';
import RiskPanel from '../../components/RiskPanel.jsx';
import { Amount, Card, Empty, ErrorBanner, Loading, PageHeader, Pager, RiskBadge, StatusBadge } from '../../components/ui.jsx';
import { api, dateTime, money } from '../../services/api.js';

export default function Transactions() {
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const navigate = useNavigate();

  useEffect(() => {
    api(`/transactions?page=${page}&size=20`).then(setData).catch(setError);
  }, [page]);

  return (
    <>
      <PageHeader title="Transactions" subtitle="Everything in and out of your accounts, newest first." />
      <ErrorBanner error={error} />
      <Card>
        {!data ? <Loading /> : data.items.length === 0 ? <Empty>No transactions yet.</Empty> : (
          <div className="-mx-5 overflow-x-auto">
            <table className="w-full min-w-[640px] text-sm">
              <thead className="text-left text-xs uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-5 py-2 font-medium">Date</th>
                  <th className="px-2 py-2 font-medium">Description</th>
                  <th className="px-2 py-2 font-medium">Status</th>
                  <th className="px-2 py-2 font-medium">Risk</th>
                  <th className="px-5 py-2 text-right font-medium">Amount</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.items.map((t) => (
                  <tr key={t.id} className="cursor-pointer hover:bg-slate-50" onClick={() => navigate(`/app/transactions/${t.id}`)}>
                    <td className="whitespace-nowrap px-5 py-3 text-slate-500">{dateTime(t.createdAt)}</td>
                    <td className="px-2 py-3">
                      <p className="font-medium text-slate-900">{t.description}</p>
                      <p className="text-xs text-slate-500">{t.direction === 'DEBIT' ? `to ${t.toName}` : `from ${t.fromName}`} &middot; {t.category.toLowerCase()}</p>
                    </td>
                    <td className="px-2 py-3"><StatusBadge status={t.status} /></td>
                    <td className="px-2 py-3">{t.direction === 'DEBIT' ? <RiskBadge level={t.riskLevel} score={t.riskScore} /> : <span className="text-xs text-slate-400">-</span>}</td>
                    <td className="px-5 py-3 text-right"><Amount value={t.amount} direction={t.direction} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <Pager page={page} totalPages={data?.totalPages} onChange={setPage} />
      </Card>
    </>
  );
}

export function TransactionDetail() {
  const { id } = useParams();
  const [detail, setDetail] = useState(null);
  const [error, setError] = useState(null);

  const load = () => api(`/transactions/${id}`).then(setDetail).catch(setError);
  useEffect(() => { load(); }, [id]); // eslint-disable-line react-hooks/exhaustive-deps

  if (error) return <ErrorBanner error={error} />;
  if (!detail) return <Loading />;
  const t = detail.transaction;
  const rows = [
    ['Reference', t.reference],
    ['Type', t.type],
    ['Category', t.category],
    ['From', `${t.fromName} · ${t.fromAccountNumber}`],
    ['To', `${t.toName} · ${t.toAccountNumber}`],
    ['Created', dateTime(t.createdAt)],
    ['Completed', dateTime(t.completedAt)],
    ['Note', t.description],
  ];
  if (t.failureReason) rows.push(['Reason', t.failureReason]);
  if (t.reviewedBy) rows.push(['Reviewed by', 'SecurePay fraud team']);

  return (
    <>
      <PageHeader title={<span className="tabular">{money(t.amount)}</span>} subtitle={t.description}
                  action={<Link to="/app/transactions" className="text-sm text-brand-700">Back to transactions</Link>} />
      <div className="grid gap-4 lg:grid-cols-2">
        <Card title="Details" action={<StatusBadge status={t.status} />}>
          <dl className="divide-y divide-slate-100 text-sm">
            {rows.map(([k, v]) => (
              <div key={k} className="flex justify-between gap-4 py-2">
                <dt className="text-slate-500">{k}</dt>
                <dd className="text-right text-slate-900">{v || '-'}</dd>
              </div>
            ))}
          </dl>
          {t.status === 'PENDING_VERIFICATION' && t.direction === 'DEBIT' && (
            <div className="mt-4"><OtpForm transactionId={t.id} onResult={() => load()} /></div>
          )}
        </Card>
        <div className="space-y-4">
          {detail.risk && <Card title="Risk assessment"><RiskPanel risk={detail.risk} /></Card>}
          <Card title="Ledger entries">
            {detail.ledger.length === 0 ? <Empty>No money has moved for this transaction.</Empty> : (
              <ul className="divide-y divide-slate-100 text-sm">
                {detail.ledger.map((e, i) => (
                  <li key={i} className="flex justify-between py-2">
                    <span className="tabular text-slate-600">{e.direction} {e.accountNumber}</span>
                    <span className="tabular">{money(e.amount)} <span className="text-xs text-slate-400">bal {money(e.balanceAfter)}</span></span>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>
      </div>
    </>
  );
}
