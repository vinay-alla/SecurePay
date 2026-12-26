import { useEffect, useState } from 'react';
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Button, Card, ErrorBanner, Loading, Notice, PageHeader, StatCard } from '../../components/ui.jsx';
import { api, dateTime, download } from '../../services/api.js';

const MODEL_NAMES = { logistic_regression: 'Logistic regression', random_forest: 'Random forest', isolation_forest: 'Isolation forest', lightgbm: 'LightGBM' };
const modelName = (m) => m.replace(/^[a-z_]+/, (k) => MODEL_NAMES[k] || k.replaceAll('_', ' '));
const pct = (v) => (v == null ? '–' : `${(v * 100).toFixed(1)}%`);

export default function MlMonitoring() {
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => { api('/admin/ml').then(setData).catch(setError); }, []);

  const saveTrainingData = async () => {
    setError(null);
    setSaving(true);
    try {
      await download('/admin/ml/training-data', 'analyst_feedback.csv');
    } catch (err) {
      setError(err);
    } finally {
      setSaving(false);
    }
  };

  if (!data) return error ? <ErrorBanner error={error} /> : <Loading rows={6} />;
  const metrics = data.model?.metrics;
  const results = metrics?.results || [];
  const chart = results.map((r) => ({ model: modelName(r.model), Precision: r.precision, Recall: r.recall, 'PR-AUC': r.pr_auc }));
  const fb = data.analystFeedback;
  const selected = results.find((r) => r.model === metrics?.selected);
  const baseline = metrics?.baseline;
  const importance = (metrics?.global_importance || []).slice(0, 8).map((f) => ({ feature: f.feature.replaceAll('_', ' '), value: f.mean_abs_shap }));
  const ds = metrics?.dataset;

  return (
    <>
      <PageHeader icon="cpu" title="ML monitoring" subtitle="Layer 3 of the hybrid engine: model quality offline, and analyst feedback in production." />
      <ErrorBanner error={error} />
      {data.serviceStatus !== 'UP' && (
        <div className="mb-4">
          <Notice tone="warning">
            ML service is <b>{data.serviceStatus}</b>. {data.enabled ? 'Start it with uvicorn (see ml-service/README.md); until then decisions use rules and behaviour only.'
              : 'It is disabled. Start the backend with ML_ENABLED=true to use it.'}
          </Notice>
        </div>
      )}
      <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
        <StatCard label="Service" value={data.serviceStatus} icon="cpu" tone={data.serviceStatus === 'UP' ? 'emerald' : 'amber'} />
        <StatCard label="Model" value={data.model?.version || '–'} icon="sparkles" tone="sky" />
        <StatCard label="Analyst-confirmed fraud" value={fb.confirmedFraud} icon="flag" tone="rose" />
        <StatCard label="Hold precision (live)" value={pct(fb.holdPrecision)} icon="target" hint={`${fb.falsePositives} false positive(s)`} />
      </div>

      {selected && baseline && (
        <Card title="Before → after" subtitle={`Same ${metrics.test_rows?.toLocaleString('en-IN')}-row test set · ${ds?.source === 'paysim' ? 'PaySim (public dataset)' : 'synthetic data'} · ${ds?.split}`} className="mt-4">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
            {[
              ['Recall (fraud caught)', baseline.recall, selected.recall],
              ['False-positive rate', baseline.false_positive_rate, selected.false_positive_rate],
              ['PR-AUC', baseline.pr_auc, selected.pr_auc],
            ].map(([label, before, after]) => (
              <div key={label} className="rounded-xl border border-slate-200 p-3">
                <p className="text-xs text-slate-500">{label}</p>
                <p className="tabular mt-1 text-lg font-semibold text-slate-900">
                  <span className="text-slate-400">{pct(before)}</span> → {pct(after)}
                </p>
              </div>
            ))}
          </div>
          <p className="mt-3 text-xs text-slate-500">
            Before: {modelName(baseline.model)}. After: <b>{modelName(selected.model)}</b> with its threshold
            ({selected.threshold.toFixed(3)}) tuned on a separate validation split for the most recall at ≤ {pct(metrics.target_fpr)} false positives.
          </p>
        </Card>
      )}

      {results.length > 0 ? (
        <div className="mt-4 grid grid-cols-1 gap-4 lg:grid-cols-5">
          <Card title="Model comparison" subtitle={`Test set: ${metrics.test_rows?.toLocaleString('en-IN')} rows · trained ${dateTime(metrics.trained_at)}`} className="lg:col-span-3">
            <div className="h-72">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={chart}>
                  <CartesianGrid strokeDasharray="3 3" vertical={false} stroke="var(--color-slate-200)" />
                  <XAxis dataKey="model" tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} />
                  <YAxis domain={[0, 1]} tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} />
                  <Tooltip formatter={(v) => pct(v)} contentStyle={{ background: 'var(--color-surface)', border: '1px solid var(--color-slate-200)', borderRadius: 8 }} />
                  <Legend />
                  <Bar dataKey="Precision" fill="#22d3ee" radius={[4, 4, 0, 0]} />
                  <Bar dataKey="Recall" fill="#4ade80" radius={[4, 4, 0, 0]} />
                  <Bar dataKey="PR-AUC" fill="#a78bfa" radius={[4, 4, 0, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          </Card>
          <Card title="Confusion matrices" subtitle={`Each model at its own tuned threshold (≤ ${pct(metrics.target_fpr ?? 0.01)} FPR on validation)`} className="lg:col-span-2">
            <div className="space-y-4">
              {results.map((r) => (
                <div key={r.model}>
                  <p className="mb-1 text-sm font-medium text-slate-800">{modelName(r.model)}{r.model === metrics.selected && <span className="ml-2 rounded bg-emerald-50 px-1.5 text-xs text-emerald-700">in use</span>}</p>
                  <div className="grid grid-cols-2 gap-1 text-center text-xs">
                    <div className="rounded bg-emerald-50 p-2 text-emerald-800">TN <b className="tabular block text-sm">{r.confusion_matrix.tn}</b></div>
                    <div className="rounded bg-amber-50 p-2 text-amber-800">FP <b className="tabular block text-sm">{r.confusion_matrix.fp}</b></div>
                    <div className="rounded bg-rose-50 p-2 text-rose-800">FN <b className="tabular block text-sm">{r.confusion_matrix.fn}</b></div>
                    <div className="rounded bg-sky-50 p-2 text-sky-800">TP <b className="tabular block text-sm">{r.confusion_matrix.tp}</b></div>
                  </div>
                  <p className="mt-1 text-xs text-slate-500">threshold {r.threshold?.toFixed(3) ?? metrics.threshold} · F1 {pct(r.f1)} · false-positive rate {pct(r.false_positive_rate)}{r.at_default_threshold && ` · recall at 0.5: ${pct(r.at_default_threshold.recall)}`}</p>
                </div>
              ))}
            </div>
          </Card>
        </div>
      ) : (
        <Card className="mt-4"><p className="text-sm text-slate-500">Model metrics appear here once the ML service is running with a trained model.</p></Card>
      )}
      {importance.length > 0 && (
        <Card title="What the model looks at" subtitle={`Mean |SHAP| per feature (log-odds) · ${metrics.explainability}`} className="mt-4">
          <div className="h-64">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={importance} layout="vertical" margin={{ left: 40 }}>
                <CartesianGrid strokeDasharray="3 3" horizontal={false} stroke="var(--color-slate-200)" />
                <XAxis type="number" tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} />
                <YAxis type="category" dataKey="feature" width={130} tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} />
                <Tooltip formatter={(v) => v.toFixed(3)} contentStyle={{ background: 'var(--color-surface)', border: '1px solid var(--color-slate-200)', borderRadius: 8 }} />
                <Bar dataKey="value" name="mean |SHAP|" fill="#a78bfa" radius={[0, 4, 4, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
          <p className="mt-2 text-xs text-slate-500">Every held or verified payment also shows its own top three model reasons next to the rule reasons in the risk panel.</p>
        </Card>
      )}

      <Card title="Learning from analysts" className="mt-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <p className="max-w-2xl text-sm text-slate-600">
            Each time an analyst decides whether a payment was fraud, that answer can teach the model. Download the answers and train with{' '}
            <code className="rounded bg-slate-100 px-1">--feedback</code> (see ml-service/README.md). The file holds amounts and risk signals, no names or account numbers.
            {ds?.analyst_feedback && <> The model in use learnt from <b>{ds.analyst_feedback.rows}</b> of them.</>}
          </p>
          <Button variant="secondary" icon="download" busy={saving} disabled={fb.confirmedFraud + fb.falsePositives === 0} onClick={saveTrainingData}>
            Download decisions
          </Button>
        </div>
        {fb.confirmedFraud + fb.falsePositives === 0 && <p className="mt-2 text-xs text-slate-500">Nothing to download until a case is resolved.</p>}
      </Card>

      <Card title="Reading these numbers" className="mt-4">
        <ul className="list-inside list-disc space-y-1 text-sm text-slate-600">
          <li><b>Precision</b>: of the transactions the model calls fraud, how many really are. Low precision means annoyed honest customers.</li>
          <li><b>Recall</b>: of all real fraud, how much the model catches. Low recall means losses.</li>
          <li><b>Threshold</b>: a bank can only send a small share of honest customers to extra checks, so each model's cut-off is set for the highest recall at ≤ 1% false positives, instead of a default 0.5. The model with the best recall at that point is in use.</li>
          <li><b>PR-AUC</b> summarises the trade-off across all thresholds. Accuracy is misleading when only 2% of transactions are fraud.</li>
          <li><b>Hold precision (live)</b> comes from analysts resolving real cases, so it reflects the whole hybrid engine, not just the model.</li>
        </ul>
      </Card>
    </>
  );
}
