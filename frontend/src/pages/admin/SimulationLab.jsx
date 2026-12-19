import { useState } from 'react';
import { Link } from 'react-router-dom';
import Icon from '../../components/icons.jsx';
import { Button, Card, PageHeader, RiskBadge, StatusBadge } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { api } from '../../services/api.js';

const SCENARIOS = [
  { id: 'NORMAL_SPENDING', title: 'Normal spending', icon: 'check', text: 'Small, regular payments to a friend from a trusted device.', expect: 'All approved' },
  { id: 'LARGE_NEW_RECIPIENT', title: 'Large payment to a stranger', icon: 'send', text: '30x the usual amount, new recipient, unknown device.', expect: 'Held or declined' },
  { id: 'VELOCITY_BURST', title: 'Velocity burst', icon: 'activity', text: 'Five payments within minutes to the same account.', expect: 'Escalates to OTP' },
  { id: 'ACCOUNT_TAKEOVER', title: 'Account takeover', icon: 'key', text: 'Password changed, then the balance drained from a new device.', expect: 'Declined' },
  { id: 'ROUND_TRIPPING', title: 'Round-tripping', icon: 'refresh', text: 'Money goes A → B → C and back to A within a day.', expect: 'Circular flow flagged' },
];

export default function SimulationLab() {
  const { toast } = useFeedback();
  const [running, setRunning] = useState(null);
  const [results, setResults] = useState([]);

  const run = async (id) => {
    setRunning(id);
    try {
      const res = await api(`/admin/simulations/${id}`, { method: 'POST' });
      setResults((r) => [res, ...r].slice(0, 5));
    } catch (err) {
      toast(err, 'error');
    } finally {
      setRunning(null);
    }
  };

  return (
    <>
      <PageHeader icon="flask" title="Fraud simulation lab"
                  subtitle="Each run creates fresh synthetic customers (named “Sim …”) and pushes scripted payments through the real pipeline." />
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-5">
        {SCENARIOS.map((s) => (
          <Card key={s.id} className="flex flex-col">
            <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-violet-50 text-violet-700"><Icon name={s.icon} /></span>
            <p className="mt-3 font-semibold text-slate-900">{s.title}</p>
            <p className="mt-1 flex-1 text-sm text-slate-600">{s.text}</p>
            <p className="mt-2 text-xs text-slate-500">Expect: {s.expect}</p>
            <Button className="mt-3" variant="secondary" icon="play" busy={running === s.id} disabled={running && running !== s.id} onClick={() => run(s.id)}>Run</Button>
          </Card>
        ))}
      </div>
      <div className="mt-6 space-y-4">
        {results.map((r, i) => (
          <Card key={i} title={SCENARIOS.find((s) => s.id === r.scenario)?.title} subtitle={r.explanation}
                action={<Link to={`/admin/network?account=${r.accounts[0]}`} className="text-sm text-brand-700">View network</Link>}>
            <ol className="space-y-3">
              {r.steps.map((s, j) => (
                <li key={j} className="rounded-xl border border-slate-200 p-3">
                  <div className="flex flex-wrap items-center gap-3">
                    <span className="flex h-6 w-6 items-center justify-center rounded-full bg-slate-100 text-xs font-semibold text-slate-600">{j + 1}</span>
                    <span className="flex-1 text-sm font-medium text-slate-800">{s.description}</span>
                    {s.level && <RiskBadge level={s.level} score={s.score} />}
                    {s.status !== 'DONE' && <StatusBadge status={s.status} />}
                  </div>
                  {s.reasons.length > 0 && s.reasons[0] !== 'No risk indicators detected' && (
                    <ul className="mt-2 space-y-0.5 pl-9 text-xs text-slate-600">{s.reasons.map((x) => <li key={x}>{x}</li>)}</ul>
                  )}
                </li>
              ))}
            </ol>
          </Card>
        ))}
      </div>
    </>
  );
}
