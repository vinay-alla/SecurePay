import { riskColors } from './ui.jsx';

const decisionText = {
  APPROVE: 'Approved automatically',
  VERIFY: 'Step-up verification (OTP) required',
  HOLD: 'Held for fraud analyst review',
  DECLINE: 'Blocked',
};

const levelName = { LOW: 'LOW', MEDIUM: 'ELEVATED', HIGH: 'HIGH', CRITICAL: 'CRITICAL' };
const SEGMENTS = 20;

/** Splits "+25 Unusually large amount: detail" into points, label and detail for display. */
function parseReason(r) {
  const m = /^\+(\d+)\s+([^:]+):\s*(.*)$/.exec(r);
  return m ? { points: m[1], label: m[2], detail: m[3] } : { points: null, label: r, detail: '' };
}

/** Explains a risk assessment as a threat readout: segmented gauge, verdict and every signal that fired. */
export default function RiskPanel({ risk }) {
  if (!risk) return null;
  const color = riskColors[risk.level];
  const lit = Math.round((risk.finalScore / 100) * SEGMENTS);
  return (
    <div className="rounded-xl border border-slate-200 bg-slate-50/60 p-4">
      <div className="flex items-start justify-between gap-3">
        <div>
          <p className="font-mono text-[10px] uppercase tracking-[0.2em] text-slate-500">Threat score</p>
          <p className="mt-1 font-mono text-xs font-semibold tracking-widest" style={{ color }}>{levelName[risk.level]}</p>
        </div>
        <span className="tabular text-3xl font-semibold" style={{ color, textShadow: `0 0 18px ${color}66` }}>
          {String(risk.finalScore).padStart(2, '0')}
          <span className="text-sm font-normal text-slate-400">/100</span>
        </span>
      </div>

      <div className="mt-3 flex gap-1" role="meter" aria-valuenow={risk.finalScore} aria-valuemin={0} aria-valuemax={100} aria-label="Threat score">
        {Array.from({ length: SEGMENTS }).map((_, i) => {
          const segColor = i < 6 ? riskColors.LOW : i < 12 ? riskColors.MEDIUM : i < 16 ? riskColors.HIGH : riskColors.CRITICAL;
          const on = i < lit;
          return (
            <span key={i} className="h-2.5 flex-1 rounded-sm transition-all"
                  style={{ background: on ? segColor : 'var(--color-slate-200)', boxShadow: on ? `0 0 6px ${segColor}99` : 'none' }} />
          );
        })}
      </div>
      <div className="mt-1 flex justify-between font-mono text-[9px] uppercase tracking-wider text-slate-400">
        <span>0</span><span>30</span><span>60</span><span>80</span><span>100</span>
      </div>

      <p className="mt-3 flex items-center gap-2 text-sm">
        <span className="h-2 w-2 rounded-full" style={{ background: color, boxShadow: `0 0 8px ${color}` }} />
        <span className="font-medium text-slate-800">{decisionText[risk.decision]}</span>
      </p>

      <ul className="mt-3 space-y-1.5">
        {risk.reasons.map((r) => {
          const { points, label, detail } = parseReason(r);
          return (
            <li key={r} className="flex gap-2 text-sm">
              {points ? (
                <span className="mt-0.5 h-fit shrink-0 rounded bg-slate-100 px-1.5 font-mono text-[11px] font-semibold text-slate-700">+{points}</span>
              ) : (
                <span className="mt-0.5 h-fit shrink-0 rounded bg-emerald-50 px-1.5 font-mono text-[11px] font-semibold text-emerald-700">OK</span>
              )}
              <span className="text-slate-700"><span className="font-medium text-slate-900">{label}</span>{detail && <span className="text-slate-500"> · {detail}</span>}</span>
            </li>
          );
        })}
      </ul>

      {risk.modelReasons?.length > 0 && (
        <div className="mt-3 rounded-lg border border-violet-200 bg-violet-50/60 p-2.5">
          <p className="font-mono text-[10px] uppercase tracking-[0.2em] text-violet-700">Model's top reasons · SHAP</p>
          <ol className="mt-1.5 space-y-1">
            {risk.modelReasons.map((r, i) => {
              const [label, ...rest] = r.split(': ');
              return (
                <li key={r} className="flex gap-2 text-sm">
                  <span className="mt-0.5 h-fit shrink-0 rounded bg-violet-200 px-1.5 font-mono text-[11px] font-semibold text-violet-700">#{i + 1}</span>
                  <span className="text-slate-700"><span className="font-medium text-slate-900">{label}</span>{rest.length > 0 && <span className="text-slate-500"> · {rest.join(': ')}</span>}</span>
                </li>
              );
            })}
          </ol>
        </div>
      )}

      <p className="mt-3 border-t border-slate-200 pt-2 font-mono text-[11px] text-slate-500">
        {risk.mlProbability !== null && risk.mlProbability !== undefined
          ? `L3 ${risk.modelVersion} · p(fraud) ${(risk.mlProbability * 100).toFixed(1)}% · rule score ${risk.ruleScore}`
          : 'L1–L2 rules + behaviour · ML layer offline or disabled'}
      </p>
    </div>
  );
}
