import { useEffect, useState } from 'react';
import { api } from '../services/api.js';
import Icon from './icons.jsx';

let cached = null;

/** GET /api/public/config once per page load: public-demo flag, demo logins, how codes are delivered. */
export function usePublicConfig() {
  const [config, setConfig] = useState(cached);
  useEffect(() => {
    if (cached) return;
    let alive = true;
    api('/public/config')
      .then((c) => { cached = c; if (alive) setConfig(c); })
      .catch(() => {});
    return () => { alive = false; };
  }, []);
  return config;
}

function untilText(iso) {
  if (!iso) return null;
  const minutes = Math.max(0, Math.round((new Date(iso).getTime() - Date.now()) / 60000));
  if (minutes < 60) return `${minutes} min`;
  return `${Math.floor(minutes / 60)} h ${minutes % 60} min`;
}

/** Thin strip at the top of every page on the public demo. */
export function DemoBanner() {
  const config = usePublicConfig();
  if (!config?.publicDemo) return null;
  const until = untilText(config.nextResetAt);
  return (
    <div className="flex flex-wrap items-center justify-center gap-x-2 bg-[#5b21b6] px-4 py-1.5 text-center text-xs text-white">
      <Icon name="info" className="h-3.5 w-3.5" />
      <span><b>Public demo.</b> All money is virtual, and the shared demo logins are used by other visitors too.</span>
      {until && <span className="opacity-90">Data resets daily at 03:00 IST (in {until}).</span>}
    </div>
  );
}

/** Click-to-fill demo logins for the sign-in page (public demo only). */
export function DemoLogins({ onPick }) {
  const config = usePublicConfig();
  if (!config?.publicDemo || !config.demoLogins?.length) return null;
  return (
    <div className="mb-5 rounded-xl border border-violet-200 bg-violet-50 p-3">
      <p className="text-xs font-semibold uppercase tracking-wide text-violet-700">Try it with a demo login</p>
      <ul className="mt-2 space-y-1.5">
        {config.demoLogins.map((l) => (
          <li key={l.email}>
            <button type="button" onClick={() => onPick(l)}
                    className="flex w-full items-center justify-between gap-2 rounded-lg bg-surface px-3 py-2 text-left text-sm shadow-sm hover:ring-2 hover:ring-violet-200">
              <span>
                <span className="font-medium text-slate-900">{l.label}</span>
                <span className="block text-xs text-slate-500">{l.email} · {l.password}{l.pin ? ` · PIN ${l.pin}` : ''}</span>
              </span>
              <span className="text-xs font-medium text-violet-700">Use</span>
            </button>
          </li>
        ))}
      </ul>
      <p className="mt-2 text-xs text-slate-500">Shared logins can&apos;t change their password, PIN or two-step settings. Register your own account to try those.</p>
    </div>
  );
}

/** The notice shown when a one-time code could not be emailed and is displayed instead. */
export function ShownCode({ code, what = 'code' }) {
  if (!code) return null;
  return (
    <div className="rounded-lg border border-sky-200 bg-sky-50 px-3 py-2 text-sm text-sky-900">
      Your {what} is <b className="tabular tracking-widest">{code}</b>
      <span className="block text-xs text-sky-800/80">Shown here because email isn&apos;t set up for this address (demo accounts use test domains).</span>
    </div>
  );
}
