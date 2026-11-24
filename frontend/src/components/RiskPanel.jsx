import { riskColors } from './ui.jsx';

const decisionText = {
  APPROVE: 'Approved automatically',
  VERIFY: 'Extra verification (OTP) required',
  HOLD: 'Held for fraud analyst review',
  DECLINE: 'Declined',
};

/** Explains a risk assessment: score meter, decision, and every reason that added points. */
export default function RiskPanel({ risk }) {
  if (!risk) return null;
  const color = riskColors[risk.level];
  return (
    <div className="rounded-lg border border-slate-200 p-4">
      <div className="flex items-baseline justify-between">
        <span className="text-sm font-medium text-slate-600">Risk score</span>
        <span className="tabular text-2xl font-semibold" style={{ color }}>
          {risk.finalScore}
          <span className="text-sm font-normal text-slate-400">/100</span>
        </span>
      </div>
      <div className="relative mt-2 h-2 rounded-full bg-slate-100">
        <div className="absolute inset-y-0 left-0 rounded-full" style={{ width: `${risk.finalScore}%`, background: color }} />
        {[30, 60, 80].map((t) => (
          <div key={t} className="absolute inset-y-0 w-px bg-surface" style={{ left: `${t}%` }} />
        ))}
      </div>
      <div className="mt-1 flex justify-between text-[10px] uppercase tracking-wide text-slate-400">
        <span>Low</span><span>Medium</span><span>High</span><span>Critical</span>
      </div>
      <p className="mt-3 text-sm">
        <span className="font-medium" style={{ color }}>{risk.level}</span>
        <span className="text-slate-500"> &middot; {decisionText[risk.decision]}</span>
      </p>
      <ul className="mt-3 space-y-1.5 text-sm text-slate-700">
        {risk.reasons.map((r) => (
          <li key={r} className="flex gap-2">
            <span className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-slate-400" />
            <span>{r}</span>
          </li>
        ))}
      </ul>
      {risk.mlProbability !== null && risk.mlProbability !== undefined ? (
        <p className="mt-3 text-xs text-slate-500">
          ML model {risk.modelVersion}: {(risk.mlProbability * 100).toFixed(1)}% fraud probability. Rule score {risk.ruleScore}.
        </p>
      ) : (
        <p className="mt-3 text-xs text-slate-400">Scored by rules and behaviour checks (ML service not used).</p>
      )}
    </div>
  );
}
