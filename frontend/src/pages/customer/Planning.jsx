import { useCallback, useEffect, useState } from 'react';
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import Icon from '../../components/icons.jsx';
import { Button, Card, Empty, ErrorBanner, Field, Input, Loading, Modal, PageHeader, Progress, Select } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, CATEGORIES, money } from '../../services/api.js';

const monthLabel = (ym) => new Date(`${ym}-01`).toLocaleDateString('en-IN', { month: 'short', year: '2-digit' });

export default function Planning() {
  const t = useT();
  const { toast, confirm, prompt } = useFeedback();
  const [budgets, setBudgets] = useState(null);
  const [goals, setGoals] = useState([]);
  const [monthly, setMonthly] = useState([]);
  const [health, setHealth] = useState(null);
  const [budgetForm, setBudgetForm] = useState({ category: 'FOOD', monthlyLimit: '' });
  const [goalOpen, setGoalOpen] = useState(false);
  const [goalForm, setGoalForm] = useState({ name: '', targetAmount: '', targetDate: '' });
  const [tomorrow] = useState(() => new Date(Date.now() + 864e5).toISOString().slice(0, 10));
  const [error, setError] = useState(null);

  const load = useCallback(() => {
    Promise.all([api('/budgets'), api('/goals'), api('/analytics/monthly?months=6'), api('/analytics/health')])
      .then(([b, g, m, h]) => { setBudgets(b); setGoals(g); setMonthly(m); setHealth(h); })
      .catch(setError);
  }, []);
  useEffect(() => { load(); }, [load]);

  const saveBudget = async (e) => {
    e.preventDefault();
    try {
      await api('/budgets', { method: 'PUT', body: { category: budgetForm.category, monthlyLimit: budgetForm.monthlyLimit } });
      toast('Budget saved');
      setBudgetForm({ ...budgetForm, monthlyLimit: '' });
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  const removeBudget = async (b) => {
    if (!(await confirm({ title: `Remove the ${b.category.toLowerCase()} budget?`, confirmLabel: 'Remove', danger: true }))) return;
    await api(`/budgets/${b.id}`, { method: 'DELETE' }).catch((err) => toast(err, 'error'));
    load();
  };

  const createGoal = async (e) => {
    e.preventDefault();
    try {
      await api('/goals', { method: 'POST', body: { ...goalForm, targetDate: goalForm.targetDate || null } });
      toast('Goal created');
      setGoalOpen(false);
      setGoalForm({ name: '', targetAmount: '', targetDate: '' });
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  const contribute = async (g, sign) => {
    const value = await prompt({ title: sign > 0 ? `Add to "${g.name}"` : `Take from "${g.name}"`, placeholder: 'Amount in INR',
      message: 'Goals track money you have set aside; this does not move money between accounts.', confirmLabel: sign > 0 ? 'Add' : 'Take out' });
    if (!value) return;
    const amount = Number(value);
    if (!Number.isFinite(amount) || amount <= 0) {
      toast('Enter a positive amount', 'error');
      return;
    }
    try {
      await api(`/goals/${g.id}/contributions`, { method: 'POST', body: { amount: (sign * amount).toFixed(2) } });
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  const removeGoal = async (g) => {
    if (!(await confirm({ title: `Delete the goal "${g.name}"?`, confirmLabel: 'Delete', danger: true }))) return;
    await api(`/goals/${g.id}`, { method: 'DELETE' }).catch((err) => toast(err, 'error'));
    load();
  };

  if (!budgets) return error ? <ErrorBanner error={error} /> : <Loading rows={6} />;
  const chart = monthly.map((m) => ({ month: monthLabel(m.month), In: Number(m.moneyIn), Out: Number(m.moneyOut) }));

  return (
    <>
      <PageHeader icon="target" title={t('nav.planning')} subtitle="Stay on top of spending and save towards what matters." />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <Card title="Income vs spending" subtitle="Last 6 months" className="lg:col-span-2">
          <div className="h-64">
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={chart}>
                <CartesianGrid strokeDasharray="3 3" vertical={false} stroke="var(--color-slate-200)" />
                <XAxis dataKey="month" tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} />
                <YAxis tick={{ fontSize: 11, fill: 'var(--color-slate-500)' }} width={60} tickFormatter={(v) => `₹${v >= 1000 ? `${Math.round(v / 1000)}k` : v}`} />
                <Tooltip formatter={(v) => money(v)} contentStyle={{ background: 'var(--color-surface)', border: '1px solid var(--color-slate-200)', borderRadius: 8 }} />
                <Legend />
                <Bar dataKey="In" fill="#22d3ee" radius={[4, 4, 0, 0]} />
                <Bar dataKey="Out" fill="#a78bfa" radius={[4, 4, 0, 0]} />
              </BarChart>
            </ResponsiveContainer>
          </div>
        </Card>
        <Card title="Financial health" subtitle={health ? `${health.score}/100 · ${health.rating}` : ''}>
          {health && (
            <ul className="space-y-4">
              {health.factors.map((f) => (
                <li key={f.name}>
                  <div className="mb-1 flex justify-between text-sm"><span className="font-medium text-slate-800">{f.name}</span><span className="tabular text-slate-500">{f.score}/{f.max}</span></div>
                  <Progress value={(f.score / f.max) * 100} tone="bg-brand-600" />
                  <p className="mt-1 text-xs text-slate-500">{f.advice}</p>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      <div className="mt-4 grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card title="Monthly budgets" subtitle="We notify you at 80% and 100%.">
          <form onSubmit={saveBudget} className="mb-4 flex flex-wrap items-end gap-2">
            <div className="w-40"><Field label="Category">
              <Select value={budgetForm.category} onChange={(e) => setBudgetForm({ ...budgetForm, category: e.target.value })}>
                {CATEGORIES.filter((c) => c !== 'TRANSFER').map((c) => <option key={c} value={c}>{c.charAt(0) + c.slice(1).toLowerCase()}</option>)}
              </Select>
            </Field></div>
            <div className="w-36"><Field label="Monthly limit">
              <Input type="number" min="1" step="1" required value={budgetForm.monthlyLimit} onChange={(e) => setBudgetForm({ ...budgetForm, monthlyLimit: e.target.value })} />
            </Field></div>
            <Button type="submit">Save</Button>
          </form>
          {budgets.length === 0 ? <Empty icon="pie">No budgets yet. Start with your biggest category.</Empty> : (
            <ul className="space-y-4">
              {budgets.map((b) => (
                <li key={b.id}>
                  <div className="flex items-center justify-between text-sm">
                    <span className="font-medium capitalize text-slate-800">{b.category.toLowerCase()}</span>
                    <span className="flex items-center gap-2">
                      <span className="tabular text-slate-600">{money(b.spent)} / {money(b.monthlyLimit)}</span>
                      <button onClick={() => removeBudget(b)} className="text-slate-400 hover:text-rose-600" aria-label={`Remove ${b.category} budget`}><Icon name="trash" className="h-4 w-4" /></button>
                    </span>
                  </div>
                  <div className="mt-1"><Progress value={b.percentUsed} /></div>
                  <p className={`mt-1 text-xs ${b.percentUsed >= 100 ? 'text-rose-700' : 'text-slate-500'}`}>
                    {b.percentUsed >= 100 ? `Over budget by ${money(Number(b.spent) - Number(b.monthlyLimit))}` : `${money(b.remaining)} left this month`}
                  </p>
                </li>
              ))}
            </ul>
          )}
        </Card>

        <Card title="Savings goals" action={<Button variant="secondary" icon="plus" onClick={() => setGoalOpen(true)}>New goal</Button>}>
          {goals.length === 0 ? <Empty icon="target" title="No goals yet">A laptop, a trip, an emergency fund: give your savings a purpose.</Empty> : (
            <ul className="space-y-5">
              {goals.map((g) => (
                <li key={g.id}>
                  <div className="flex items-center justify-between gap-2">
                    <span className="font-medium text-slate-900">{g.name}</span>
                    <span className="tabular text-sm text-slate-600">{money(g.savedAmount)} / {money(g.targetAmount)}</span>
                  </div>
                  <div className="mt-1"><Progress value={g.percent} tone={g.percent >= 100 ? 'bg-emerald-500' : 'bg-brand-600'} /></div>
                  <div className="mt-2 flex flex-wrap items-center justify-between gap-2 text-xs text-slate-500">
                    <span>
                      {g.percent >= 100 ? 'Goal reached!' : g.targetDate ? `${money(g.monthlyNeeded)}/month to reach it by ${g.targetDate}` : `${g.percent}% saved`}
                    </span>
                    <span className="flex gap-1">
                      <Button variant="secondary" className="!px-2 !py-1 text-xs" onClick={() => contribute(g, 1)}>Add</Button>
                      <Button variant="secondary" className="!px-2 !py-1 text-xs" onClick={() => contribute(g, -1)}>Take out</Button>
                      <Button variant="ghost" className="!px-2 !py-1 text-xs text-rose-700 hover:bg-rose-50" onClick={() => removeGoal(g)}>Delete</Button>
                    </span>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      {goalOpen && (
        <Modal title="New savings goal" onClose={() => setGoalOpen(false)}>
          <form onSubmit={createGoal} className="space-y-4">
            <Field label="Name"><Input required maxLength={80} value={goalForm.name} onChange={(e) => setGoalForm({ ...goalForm, name: e.target.value })} placeholder="Emergency fund" /></Field>
            <Field label="Target amount"><Input type="number" min="1" step="0.01" required value={goalForm.targetAmount} onChange={(e) => setGoalForm({ ...goalForm, targetAmount: e.target.value })} /></Field>
            <Field label="Target date (optional)"><Input type="date" min={tomorrow} value={goalForm.targetDate} onChange={(e) => setGoalForm({ ...goalForm, targetDate: e.target.value })} /></Field>
            <Button type="submit" className="w-full">Create goal</Button>
          </form>
        </Modal>
      )}
    </>
  );
}
