// Shared UI building blocks. Colours come from tokens in index.css, so everything works in dark mode too.
import { useEffect, useId, useLayoutEffect, useRef } from 'react';
import { money } from '../services/api.js';
import Icon from './icons.jsx';

export function Card({ title, subtitle, action, children, className = '', padded = true }) {
  return (
    <section className={`cyber-card rounded-2xl border border-slate-200 bg-surface shadow-sm ${padded ? 'p-5' : ''} ${className}`}>
      {(title || action) && (
        <div className={`mb-4 flex items-start justify-between gap-3 ${padded ? '' : 'px-5 pt-5'}`}>
          <div>
            {title && <h2 className="text-base font-semibold text-slate-900">{title}</h2>}
            {subtitle && <p className="mt-0.5 text-xs text-slate-500">{subtitle}</p>}
          </div>
          {action}
        </div>
      )}
      {children}
    </section>
  );
}

export function PageHeader({ title, subtitle, action, icon }) {
  return (
    <div className="mb-6 flex flex-wrap items-end justify-between gap-3">
      <div className="flex items-center gap-3">
        {icon && (
          <span className="hidden h-11 w-11 items-center justify-center rounded-xl border border-brand-200 bg-brand-50 text-brand-700 shadow-[0_0_18px_-6px_var(--color-neon)] sm:flex">
            <Icon name={icon} className="h-6 w-6" />
          </span>
        )}
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900">{title}</h1>
          {subtitle && <p className="mt-1 text-sm text-slate-500">{subtitle}</p>}
        </div>
      </div>
      {action}
    </div>
  );
}

const buttonStyles = {
  primary: 'bg-primary text-primary-fg font-semibold shadow-sm hover:bg-primary-hover disabled:opacity-50',
  secondary: 'border border-slate-300 bg-surface text-slate-700 hover:bg-slate-50 disabled:opacity-50',
  danger: 'bg-rose-600 text-white shadow-sm hover:bg-rose-700 disabled:opacity-50',
  ghost: 'text-brand-700 hover:bg-brand-50 disabled:opacity-50',
};

export function Button({ variant = 'primary', icon, busy = false, className = '', children, disabled, ...props }) {
  return (
    <button
      className={`inline-flex items-center justify-center gap-2 rounded-lg px-4 py-2 text-sm font-medium transition-colors disabled:cursor-not-allowed ${buttonStyles[variant]} ${className}`}
      disabled={disabled || busy}
      aria-busy={busy || undefined}
      {...props}
    >
      {busy ? <Spinner /> : icon && <Icon name={icon} className="h-4 w-4" />}
      {children}
    </button>
  );
}

export function Spinner({ className = 'h-4 w-4' }) {
  return <span className={`inline-block animate-spin rounded-full border-2 border-current border-r-transparent ${className}`} aria-hidden="true" />;
}

export function Field({ label, error, hint, children }) {
  return (
    <label className="block">
      <span className="mb-1 block text-sm font-medium text-slate-700">{label}</span>
      {children}
      {hint && !error && <span className="mt-1 block text-xs text-slate-500">{hint}</span>}
      {error && <span className="mt-1 block text-xs text-rose-700" role="alert">{error}</span>}
    </label>
  );
}

export const inputClass =
  'w-full rounded-lg border border-slate-300 bg-surface px-3 py-2 text-sm text-slate-900 placeholder:text-slate-400 outline-none transition focus:border-brand-600 focus:ring-2 focus:ring-brand-100';

export function Input(props) {
  return <input className={inputClass} {...props} />;
}

export function Textarea(props) {
  return <textarea className={`${inputClass} min-h-24`} {...props} />;
}

export function Select({ children, ...props }) {
  return (
    <select className={inputClass} {...props}>
      {children}
    </select>
  );
}

export function Toggle({ checked, onChange, label, description, disabled }) {
  const id = useId();
  return (
    <div className="flex items-start justify-between gap-4">
      <div>
        <label htmlFor={id} className="text-sm font-medium text-slate-800">{label}</label>
        {description && <p className="text-xs text-slate-500">{description}</p>}
      </div>
      <button id={id} type="button" role="switch" aria-checked={checked} disabled={disabled} onClick={() => onChange(!checked)}
              className={`relative inline-flex h-6 w-11 shrink-0 items-center rounded-full transition-colors disabled:opacity-50 ${checked ? 'bg-brand-600' : 'bg-slate-300'}`}>
        <span className={`inline-block h-5 w-5 rounded-full bg-white shadow transition-transform ${checked ? 'translate-x-5' : 'translate-x-0.5'}`} />
      </button>
    </div>
  );
}

export function Tabs({ tabs, value, onChange }) {
  return (
    <div role="tablist" className="inline-flex flex-wrap gap-1 rounded-xl bg-slate-100 p-1">
      {tabs.map((t) => (
        <button key={t.value} role="tab" aria-selected={value === t.value} onClick={() => onChange(t.value)}
                className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-sm font-medium transition ${value === t.value ? 'bg-surface text-slate-900 shadow-sm' : 'text-slate-600 hover:text-slate-900'}`}>
          {t.icon && <Icon name={t.icon} className="h-4 w-4" />}
          {t.label}
          {t.count > 0 && <span className="rounded-full bg-rose-600 px-1.5 text-[11px] text-white">{t.count}</span>}
        </button>
      ))}
    </div>
  );
}

export function Progress({ value, tone }) {
  const pct = Math.max(0, Math.min(100, value || 0));
  const color = tone || (pct >= 100 ? 'bg-rose-500' : pct >= 80 ? 'bg-amber-500' : 'bg-brand-600');
  return (
    <div className="h-2 rounded-full bg-slate-100" role="progressbar" aria-valuenow={Math.round(pct)} aria-valuemin={0} aria-valuemax={100}>
      <div className={`h-2 rounded-full transition-all ${color}`} style={{ width: `${pct}%` }} />
    </div>
  );
}

export function ErrorBanner({ error }) {
  if (!error) return null;
  return (
    <div role="alert" className="mb-4 flex items-start gap-2 rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-700">
      <Icon name="alert" className="mt-0.5 h-4 w-4 shrink-0" />
      <span>{typeof error === 'string' ? error : error.message}</span>
    </div>
  );
}

export function Notice({ tone = 'info', children, icon }) {
  const tones = {
    info: ['border-sky-200 bg-sky-50 text-sky-800', 'info'],
    success: ['border-emerald-200 bg-emerald-50 text-emerald-800', 'check'],
    warning: ['border-amber-200 bg-amber-50 text-amber-800', 'alert'],
    danger: ['border-rose-200 bg-rose-50 text-rose-800', 'alert'],
  };
  const [cls, defaultIcon] = tones[tone];
  return (
    <div className={`flex items-start gap-2 rounded-lg border px-4 py-3 text-sm ${cls}`}>
      <Icon name={icon || defaultIcon} className="mt-0.5 h-4 w-4 shrink-0" />
      <div className="flex-1">{children}</div>
    </div>
  );
}

const statusTones = {
  COMPLETED: 'bg-emerald-50 text-emerald-700 ring-emerald-200',
  ACTIVE: 'bg-emerald-50 text-emerald-700 ring-emerald-200',
  RESOLVED: 'bg-emerald-50 text-emerald-700 ring-emerald-200',
  PENDING_VERIFICATION: 'bg-amber-50 text-amber-700 ring-amber-200',
  OPEN: 'bg-amber-50 text-amber-700 ring-amber-200',
  PAUSED: 'bg-amber-50 text-amber-700 ring-amber-200',
  IN_PROGRESS: 'bg-sky-50 text-sky-700 ring-sky-200',
  INVESTIGATING: 'bg-sky-50 text-sky-700 ring-sky-200',
  HELD: 'bg-orange-50 text-orange-700 ring-orange-200',
  FROZEN: 'bg-sky-50 text-sky-700 ring-sky-200',
  REVERSED: 'bg-violet-50 text-violet-700 ring-violet-200',
  DECLINED: 'bg-rose-50 text-rose-700 ring-rose-200',
  FAILED: 'bg-slate-100 text-slate-600 ring-slate-200',
  CLOSED: 'bg-slate-100 text-slate-600 ring-slate-200',
  CANCELLED: 'bg-slate-100 text-slate-600 ring-slate-200',
  CONFIRMED_FRAUD: 'bg-rose-50 text-rose-700 ring-rose-200',
  FALSE_POSITIVE: 'bg-emerald-50 text-emerald-700 ring-emerald-200',
  CUSTOMER_ERROR: 'bg-amber-50 text-amber-700 ring-amber-200',
  NO_ACTION: 'bg-slate-100 text-slate-600 ring-slate-200',
};

const statusLabels = { PENDING_VERIFICATION: 'NEEDS OTP', IN_PROGRESS: 'IN PROGRESS' };

export function StatusBadge({ status }) {
  if (!status) return null;
  return (
    <span className={`inline-flex whitespace-nowrap rounded-full px-2 py-0.5 text-xs font-medium ring-1 ring-inset ${statusTones[status] || statusTones.FAILED}`}>
      {statusLabels[status] || status.replaceAll('_', ' ')}
    </span>
  );
}

// Bright enough to read on the dark console and still on white.
export const riskColors = { LOW: '#10b981', MEDIUM: '#f59e0b', HIGH: '#f97316', CRITICAL: '#f43f5e' };

export function RiskBadge({ level, score }) {
  if (!level) return <span className="text-xs text-slate-400">-</span>;
  return (
    <span className="inline-flex items-center gap-1.5 text-xs font-medium" style={{ color: riskColors[level] }}>
      <span className="h-2 w-2 rounded-full" style={{ background: riskColors[level] }} />
      {level}
      {score !== undefined && score !== null && <span className="tabular text-slate-500">({score})</span>}
    </span>
  );
}

export function Amount({ value, direction, className = '' }) {
  const sign = direction === 'DEBIT' ? '−' : direction === 'CREDIT' ? '+' : '';
  const color = direction === 'CREDIT' ? 'text-emerald-700' : 'text-slate-900';
  return <span className={`tabular font-medium ${color} ${className}`}>{sign}{money(value)}</span>;
}

export function Empty({ icon = 'folder', title, children, action }) {
  return (
    <div className="flex flex-col items-center px-4 py-10 text-center">
      <span className="mb-3 flex h-12 w-12 items-center justify-center rounded-full bg-slate-100 text-slate-400"><Icon name={icon} className="h-6 w-6" /></span>
      {title && <p className="font-medium text-slate-800">{title}</p>}
      {children && <p className="mt-1 max-w-sm text-sm text-slate-500">{children}</p>}
      {action && <div className="mt-4">{action}</div>}
    </div>
  );
}

export function Skeleton({ className = 'h-4 w-full' }) {
  return <div className={`animate-pulse rounded-md bg-slate-100 ${className}`} />;
}

export function Loading({ rows = 4 }) {
  return (
    <div className="space-y-3 py-2" aria-busy="true" aria-label="Loading">
      {Array.from({ length: rows }).map((_, i) => <Skeleton key={i} className={`h-10 ${i % 2 ? 'w-11/12' : 'w-full'}`} />)}
    </div>
  );
}

export function StatCard({ label, value, icon, tone = 'brand', hint, to }) {
  const tones = {
    brand: 'bg-brand-50 text-brand-700', emerald: 'bg-emerald-50 text-emerald-700', amber: 'bg-amber-50 text-amber-700',
    rose: 'bg-rose-50 text-rose-700', sky: 'bg-sky-50 text-sky-700', orange: 'bg-orange-50 text-orange-700',
  };
  return (
    <div className="cyber-card rounded-2xl border border-slate-200 bg-surface p-4 shadow-sm">
      <div className="flex items-center justify-between gap-2">
        <p className="text-xs font-medium text-slate-500">{label}</p>
        {icon && <span className={`flex h-8 w-8 items-center justify-center rounded-lg ${tones[tone]}`}><Icon name={icon} className="h-4 w-4" /></span>}
      </div>
      <p className="tabular mt-2 break-words text-xl font-semibold text-slate-900">{value}</p>
      {hint && <p className="mt-0.5 text-xs text-slate-500">{hint}</p>}
      {to}
    </div>
  );
}

export function Pager({ page, totalPages, onChange }) {
  if (!totalPages || totalPages <= 1) return null;
  return (
    <div className="mt-4 flex items-center justify-end gap-2 text-sm">
      <Button variant="secondary" disabled={page === 0} onClick={() => onChange(page - 1)}>Previous</Button>
      <span className="text-slate-500">Page {page + 1} of {totalPages}</span>
      <Button variant="secondary" disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}>Next</Button>
    </div>
  );
}

export function Modal({ title, onClose, children, wide = false }) {
  const ref = useRef(null);
  const closeRef = useRef(onClose);
  useLayoutEffect(() => { closeRef.current = onClose; });
  // Runs once per opening: callers usually pass an inline onClose, which must not re-trigger focus.
  useEffect(() => {
    const previous = document.activeElement;
    ref.current?.querySelector('input,select,textarea')?.focus();
    const onKey = (e) => e.key === 'Escape' && closeRef.current();
    window.addEventListener('keydown', onKey);
    document.body.style.overflow = 'hidden';
    return () => {
      window.removeEventListener('keydown', onKey);
      document.body.style.overflow = '';
      previous?.focus?.();
    };
  }, []);
  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center bg-slate-900/50 p-0 animate-in sm:items-center sm:p-4" onClick={onClose}>
      <div ref={ref} role="dialog" aria-modal="true" aria-label={typeof title === 'string' ? title : undefined}
           className={`max-h-[92vh] w-full overflow-y-auto rounded-t-2xl bg-surface p-6 shadow-2xl animate-slide sm:rounded-2xl ${wide ? 'sm:max-w-2xl' : 'sm:max-w-md'}`}
           onClick={(e) => e.stopPropagation()}>
        <div className="mb-4 flex items-center justify-between gap-3">
          <h3 className="text-lg font-semibold text-slate-900">{title}</h3>
          <button onClick={onClose} className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-600" aria-label="Close">
            <Icon name="x" />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}

export function KeyValue({ rows }) {
  return (
    <dl className="divide-y divide-slate-100 text-sm">
      {rows.filter(Boolean).map(([k, v]) => (
        <div key={k} className="flex justify-between gap-4 py-2">
          <dt className="shrink-0 text-slate-500">{k}</dt>
          {/* References and emails are one long word: let them wrap instead of widening the page. */}
          <dd className="min-w-0 wrap-anywhere text-right text-slate-900">{v ?? '-'}</dd>
        </div>
      ))}
    </dl>
  );
}
