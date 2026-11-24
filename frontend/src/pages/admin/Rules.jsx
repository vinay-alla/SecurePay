import { useEffect, useState } from 'react';
import { Button, Card, ErrorBanner, Loading, Notice, PageHeader, inputClass } from '../../components/ui.jsx';
import { api, dateTime } from '../../services/api.js';

const kindText = {
  SCORING: 'Adds points to the risk score when it matches',
  LIMIT: 'Hard limit: the transaction fails, whatever the score',
  THRESHOLD: 'Score boundary between risk bands',
};

function RuleRow({ rule, onSaved }) {
  const [draft, setDraft] = useState({ points: rule.points, threshold: rule.threshold ?? '', enabled: rule.enabled });
  const [error, setError] = useState(null);
  const dirty = draft.points !== rule.points || String(draft.threshold) !== String(rule.threshold ?? '') || draft.enabled !== rule.enabled;

  const save = async () => {
    setError(null);
    try {
      const body = { enabled: draft.enabled };
      if (rule.kind === 'SCORING') body.points = Number(draft.points);
      if (draft.threshold !== '') body.threshold = Number(draft.threshold);
      onSaved(await api(`/admin/rules/${rule.id}`, { method: 'PATCH', body }));
    } catch (err) {
      setError(err);
    }
  };

  return (
    <tr className="align-top">
      <td className="px-5 py-3">
        <p className="font-medium text-slate-900">{rule.name}</p>
        <p className="text-xs text-slate-500">{rule.description}</p>
        {error && <p className="mt-1 text-xs text-rose-600">{error.message}</p>}
      </td>
      <td className="px-2 py-3">
        {rule.kind === 'SCORING'
          ? <input type="number" min="0" max="100" className={`${inputClass} w-20`} value={draft.points} onChange={(e) => setDraft({ ...draft, points: e.target.value })} />
          : <span className="text-xs text-slate-400">-</span>}
      </td>
      <td className="px-2 py-3">
        <input type="number" min="0" step="any" className={`${inputClass} w-28`} value={draft.threshold} placeholder="-"
               onChange={(e) => setDraft({ ...draft, threshold: e.target.value })} />
      </td>
      <td className="px-2 py-3">
        <input type="checkbox" className="mt-2 h-4 w-4 accent-teal-700" checked={draft.enabled} onChange={(e) => setDraft({ ...draft, enabled: e.target.checked })} />
      </td>
      <td className="px-5 py-3 text-right">
        <Button variant={dirty ? 'primary' : 'secondary'} disabled={!dirty} onClick={save}>Save</Button>
        <p className="mt-1 text-[11px] text-slate-400">{dateTime(rule.updatedAt)}</p>
      </td>
    </tr>
  );
}

export default function Rules() {
  const [rules, setRules] = useState(null);
  const [error, setError] = useState(null);
  const [saved, setSaved] = useState(null);

  useEffect(() => { api('/admin/rules').then(setRules).catch(setError); }, []);

  const onSaved = (r) => {
    setRules(rules.map((x) => (x.id === r.id ? r : x)));
    setSaved(`${r.name} updated. The change is in the audit log and applies to the next transaction.`);
  };

  if (!rules) return error ? <ErrorBanner error={error} /> : <Loading />;

  return (
    <>
      <PageHeader title="Fraud rules" subtitle="Tune the hybrid engine without redeploying. Every change is audited." />
      {saved && <div className="mb-4"><Notice tone="success">{saved}</Notice></div>}
      {['SCORING', 'LIMIT', 'THRESHOLD'].map((kind) => (
        <Card key={kind} title={`${kind.charAt(0)}${kind.slice(1).toLowerCase()} rules`} className="mb-4">
          <p className="-mt-2 mb-3 text-sm text-slate-500">{kindText[kind]}</p>
          <div className="-mx-5 overflow-x-auto">
            <table className="w-full min-w-[720px] text-sm">
              <thead className="text-left text-xs uppercase tracking-wide text-slate-500">
                <tr><th className="px-5 py-2">Rule</th><th className="px-2 py-2">Points</th><th className="px-2 py-2">Threshold</th><th className="px-2 py-2">On</th><th className="px-5 py-2" /></tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {rules.filter((r) => r.kind === kind).map((r) => <RuleRow key={`${r.id}-${r.updatedAt}`} rule={r} onSaved={onSaved} />)}
              </tbody>
            </table>
          </div>
        </Card>
      ))}
    </>
  );
}
