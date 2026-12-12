import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import Icon from '../components/icons.jsx';

// Toast notifications and promise-based confirm/prompt dialogs, replacing window.alert/confirm/prompt.
const FeedbackContext = createContext(null);

const toastStyles = {
  success: { icon: 'check', cls: 'border-emerald-200 bg-surface text-slate-800', iconCls: 'bg-emerald-50 text-emerald-700' },
  error: { icon: 'alert', cls: 'border-rose-200 bg-surface text-slate-800', iconCls: 'bg-rose-50 text-rose-700' },
  info: { icon: 'info', cls: 'border-sky-200 bg-surface text-slate-800', iconCls: 'bg-sky-50 text-sky-700' },
};

function Dialog({ dialog, onClose }) {
  const [value, setValue] = useState('');
  const inputRef = useRef(null);
  const confirmRef = useRef(null);

  // onClose is stable (useCallback), and dialog only changes when a new dialog opens.
  useEffect(() => {
    const el = dialog.prompt ? inputRef.current : confirmRef.current;
    el?.focus();
    const onKey = (e) => e.key === 'Escape' && onClose(dialog.prompt ? null : false);
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [dialog, onClose]);

  const submit = (e) => {
    e.preventDefault();
    if (dialog.prompt && !value.trim()) return;
    onClose(dialog.prompt ? value.trim() : true);
  };

  return (
    <div className="fixed inset-0 z-[60] flex items-center justify-center bg-slate-900/50 p-4 animate-in" role="presentation"
         onClick={() => onClose(dialog.prompt ? null : false)}>
      <form role="alertdialog" aria-modal="true" aria-labelledby="dlg-title" onSubmit={submit}
            className="w-full max-w-md rounded-2xl bg-surface p-6 shadow-2xl animate-slide" onClick={(e) => e.stopPropagation()}>
        <div className="flex gap-3">
          <span className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-full ${dialog.danger ? 'bg-rose-50 text-rose-700' : 'bg-brand-50 text-brand-700'}`}>
            <Icon name={dialog.danger ? 'alert' : 'info'} />
          </span>
          <div className="flex-1">
            <h2 id="dlg-title" className="text-lg font-semibold text-slate-900">{dialog.title}</h2>
            {dialog.message && <p className="mt-1 text-sm text-slate-600">{dialog.message}</p>}
            {dialog.prompt && (
              <input ref={inputRef} value={value} onChange={(e) => setValue(e.target.value)} placeholder={dialog.placeholder}
                     maxLength={255} aria-label={dialog.title}
                     className="mt-3 w-full rounded-lg border border-slate-300 bg-surface px-3 py-2 text-sm outline-none focus:border-brand-600 focus:ring-2 focus:ring-brand-100" />
            )}
          </div>
        </div>
        <div className="mt-6 flex justify-end gap-2">
          <button type="button" onClick={() => onClose(dialog.prompt ? null : false)}
                  className="rounded-lg border border-slate-300 bg-surface px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50">
            Cancel
          </button>
          <button ref={confirmRef} type="submit" disabled={dialog.prompt && !value.trim()}
                  className={`rounded-lg px-4 py-2 text-sm font-semibold disabled:opacity-50 ${dialog.danger ? 'bg-rose-600 text-white hover:bg-rose-700' : 'bg-primary text-primary-fg hover:bg-primary-hover'}`}>
            {dialog.confirmLabel || 'Confirm'}
          </button>
        </div>
      </form>
    </div>
  );
}

export function FeedbackProvider({ children }) {
  const [toasts, setToasts] = useState([]);
  const [dialog, setDialog] = useState(null);
  const resolver = useRef(null);

  const dismiss = useCallback((id) => setToasts((all) => all.filter((t) => t.id !== id)), []);

  const toast = useCallback((message, type = 'success') => {
    const id = Math.random().toString(36).slice(2);
    setToasts((all) => [...all.slice(-3), { id, message: typeof message === 'string' ? message : message?.message, type }]);
    setTimeout(() => dismiss(id), type === 'error' ? 7000 : 4500);
  }, [dismiss]);

  const ask = useCallback((options) => new Promise((resolve) => {
    resolver.current = resolve;
    // A fresh id remounts the dialog, so each prompt starts with an empty input.
    setDialog({ ...options, id: Math.random().toString(36).slice(2) });
  }), []);

  const close = useCallback((result) => {
    resolver.current?.(result);
    resolver.current = null;
    setDialog(null);
  }, []);

  const value = useMemo(() => ({
    toast,
    confirm: (options) => ask({ ...options, prompt: false }),
    prompt: (options) => ask({ ...options, prompt: true }),
  }), [toast, ask]);

  return (
    <FeedbackContext.Provider value={value}>
      {children}
      <div className="pointer-events-none fixed bottom-4 right-4 z-[70] flex w-[calc(100%-2rem)] max-w-sm flex-col gap-2" aria-live="polite">
        {toasts.map((t) => {
          const s = toastStyles[t.type] || toastStyles.info;
          return (
            <div key={t.id} role="status" className={`pointer-events-auto flex items-start gap-3 rounded-xl border p-3 shadow-lg animate-slide ${s.cls}`}>
              <span className={`flex h-7 w-7 shrink-0 items-center justify-center rounded-full ${s.iconCls}`}><Icon name={s.icon} className="h-4 w-4" /></span>
              <p className="flex-1 pt-0.5 text-sm">{t.message}</p>
              <button onClick={() => dismiss(t.id)} className="text-slate-400 hover:text-slate-600" aria-label="Dismiss"><Icon name="x" className="h-4 w-4" /></button>
            </div>
          );
        })}
      </div>
      {dialog && <Dialog key={dialog.id} dialog={dialog} onClose={close} />}
    </FeedbackContext.Provider>
  );
}

export const useFeedback = () => useContext(FeedbackContext);
