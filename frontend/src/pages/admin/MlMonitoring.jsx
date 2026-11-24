import { useEffect, useState } from 'react';
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Card, ErrorBanner, Loading, Notice, PageHeader, StatCard } from '../../components/ui.jsx';
import { api, dateTime } from '../../services/api.js';

const pct = (v) => (v == null ? '–' : `${(v * 100).toFixed(1)}%`);

export default function MlMonitoring() {
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);

  useEffect(() => { api('/admin/ml').then(setData).catch(setError); }, []);

  if (!data) return error ? <ErrorBanner error={error} /> : <Loading rows={6} />;
  const metrics = data.model?.metrics;
  const results = metrics?.results || [];
  const chart = results.map((r) => ({ model: r.model.replaceAll('_', ' '), Precision: r.precision, Recall: r.recall, 'PR-AUC': r.pr_auc }));
  const fb = data.analystFeedback;

  return (
    <>
      <PageHeader icon="cpu" title="ML monitoring" subtitle="Layer 3 of the hybrid engine: model quality offline, and analyst feedback in production." />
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

      {results.length > 0 ? (
        <div className="mt-4 grid gap-4 lg:grid-cols-5">
          <Card title="Model comparison" subtitle={`Test set: ${metrics.test_rows?.toLocaleString('en-IN')} rows · trained ${dateTime(metrics.trained_at)}`} className="lg:col-span-3">
            <div className="h-72">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={chart}>
                  <CartesianGrid strokeDasharray="3 3" vertical={false} stroke="var(--color-slate-200)" />
                  <XAxis dataKey="model" tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} />
                  <YAxis domain={[0, 1]} tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} />
                  <Tooltip formatter={(v) => pct(v)} contentStyle={{ background: 'var(--color-surface)', border: '1px solid var(--color-slate-200)', borderRadius: 8 }} />
                  <Legend />
                  <Bar dataKey="Precision" fill="#0d9488" radius={[4, 4, 0, 0]} />
                  <Bar dataKey="Recall" fill="#f59e0b" radius={[4, 4, 0, 0]} />
                  <Bar dataKey="PR-AUC" fill="#6366f1" radius={[4, 4, 0, 0]} />
                </BarChart>
              </ResponsiveContainer>
            </div>
          </Card>
          <Card title="Confusion matrices" subtitle={`Threshold ${metrics.threshold}`} className="lg:col-span-2">
            <div className="space-y-4">
              {results.map((r) => (
                <div key={r.model}>
                  <p className="mb-1 text-sm font-medium capitalize text-slate-800">{r.model.replaceAll('_', ' ')}{r.model === metrics.selected && <span className="ml-2 rounded bg-emerald-50 px-1.5 text-xs text-emerald-700">in use</span>}</p>
                  <div className="grid grid-cols-2 gap-1 text-center text-xs">
                    <div className="rounded bg-emerald-50 p-2 text-emerald-800">TN <b className="tabular block text-sm">{r.confusion_matrix.tn}</b></div>
                    <div className="rounded bg-amber-50 p-2 text-amber-800">FP <b className="tabular block text-sm">{r.confusion_matrix.fp}</b></div>
                    <div className="rounded bg-rose-50 p-2 text-rose-800">FN <b className="tabular block text-sm">{r.confusion_matrix.fn}</b></div>
                    <div className="rounded bg-sky-50 p-2 text-sky-800">TP <b className="tabular block text-sm">{r.confusion_matrix.tp}</b></div>
                  </div>
                  <p className="mt-1 text-xs text-slate-500">F1 {pct(r.f1)} · false-positive rate {pct(r.false_positive_rate)} · accuracy {pct(r.accuracy)}</p>
                </div>
              ))}
            </div>
          </Card>
        </div>
      ) : (
        <Card className="mt-4"><p className="text-sm text-slate-500">Model metrics appear here once the ML service is running with a trained model.</p></Card>
      )}
      <Card title="Reading these numbers" className="mt-4">
        <ul className="list-inside list-disc space-y-1 text-sm text-slate-600">
          <li><b>Precision</b>: of the transactions the model calls fraud, how many really are. Low precision means annoyed honest customers.</li>
          <li><b>Recall</b>: of all real fraud, how much the model catches. Low recall means losses.</li>
          <li><b>PR-AUC</b> summarises the trade-off across thresholds and is how the model in use was chosen. Accuracy is misleading when only 2% of transactions are fraud.</li>
          <li><b>Hold precision (live)</b> comes from analysts resolving real cases, so it reflects the whole hybrid engine, not just the model.</li>
        </ul>
      </Card>
    </>
  );
}
