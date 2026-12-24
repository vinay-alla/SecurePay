import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import ErrorBoundary from './ErrorBoundary.jsx';
import { useAuth } from '../context/AuthContext.jsx';
import { useLive, useLiveStatus } from '../context/Live.jsx';
import { LANGUAGES, usePreferences } from '../context/Preferences.jsx';
import { api, initials } from '../services/api.js';
import { DemoBanner } from './DemoBanner.jsx';
import Icon from './icons.jsx';

const customerNav = [
  { group: 'nav.group.pay', items: [
    { to: '/app', key: 'nav.dashboard', icon: 'home', end: true },
    { to: '/app/pay', key: 'nav.pay', icon: 'send' },
    { to: '/app/qr', key: 'nav.qr', icon: 'qr' },
    { to: '/app/people', key: 'nav.people', icon: 'users' },
    { to: '/app/beneficiaries', key: 'nav.beneficiaries', icon: 'userCheck' },
    { to: '/app/requests', key: 'nav.requests', icon: 'arrowDownLeft', badge: 'requests' },
    { to: '/app/payments', key: 'nav.payments', icon: 'receipt' },
  ] },
  { group: 'nav.group.money', items: [
    { to: '/app/transactions', key: 'nav.transactions', icon: 'list' },
    { to: '/app/accounts', key: 'nav.accounts', icon: 'wallet' },
    { to: '/app/cards', key: 'nav.cards', icon: 'card' },
    { to: '/app/schedules', key: 'nav.schedules', icon: 'calendar' },
    { to: '/app/planning', key: 'nav.planning', icon: 'target' },
  ] },
  { group: 'nav.group.account', items: [
    { to: '/app/notifications', key: 'nav.notifications', icon: 'bell', badge: 'alerts' },
    { to: '/app/support', key: 'nav.support', icon: 'help' },
    { to: '/app/security', key: 'nav.security', icon: 'shield' },
  ] },
];

const adminNav = [
  { group: 'nav.group.ops', items: [
    { to: '/admin', key: 'nav.overview', icon: 'gauge', end: true },
    { to: '/admin/review', key: 'nav.review', icon: 'eye' },
    { to: '/admin/cases', key: 'nav.cases', icon: 'flag' },
    { to: '/admin/support', key: 'nav.desk', icon: 'chat' },
    { to: '/admin/transactions', key: 'nav.monitor', icon: 'activity' },
    { to: '/admin/customers', key: 'nav.customers', icon: 'users' },
  ] },
  { group: 'nav.group.intel', items: [
    { to: '/admin/network', key: 'nav.network', icon: 'network' },
    { to: '/admin/ml', key: 'nav.ml', icon: 'cpu' },
    { to: '/admin/lab', key: 'nav.lab', icon: 'flask' },
  ] },
  { group: 'nav.group.config', items: [
    { to: '/admin/rules', key: 'nav.rules', icon: 'sliders' },
    { to: '/admin/audit', key: 'nav.audit', icon: 'scroll' },
  ] },
];

/** Mobile bottom tab bar, payment-app style, with a raised Scan button in the middle. */
const tabs = [
  { to: '/app', key: 'nav.dashboard', icon: 'home', end: true },
  { to: '/app/people', key: 'nav.people', icon: 'users' },
  { to: '/app/qr', key: 'nav.scan', icon: 'qr', primary: true },
  { to: '/app/transactions', key: 'nav.transactions', icon: 'list' },
  { to: '/app/security', key: 'nav.me', icon: 'shield' },
];

export function Logo({ className = '', light = false }) {
  // Each logo needs its own gradient id: a shared id breaks when the first copy sits in a hidden element.
  const gradientId = `logo-${useId().replace(/:/g, '')}`;
  return (
    <span className={`inline-flex items-center gap-2 font-bold ${light ? 'text-white' : 'text-slate-900'} ${className}`}>
      <svg viewBox="0 0 32 32" className="h-8 w-8" aria-hidden="true">
        <defs>
          <linearGradient id={gradientId} x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" stopColor="#6366f1" />
            <stop offset="0.6" stopColor="#7c3aed" />
            <stop offset="1" stopColor="#c026d3" />
          </linearGradient>
        </defs>
        <rect x="2" y="2" width="28" height="28" rx="9" fill={`url(#${gradientId})`} />
        <path d="M16 7.5 9.5 10v5c0 4.4 2.8 7.9 6.5 9 3.7-1.1 6.5-4.6 6.5-9v-5z" fill="#fff" fillOpacity="0.95" />
        <path d="m13 15.6 2.2 2.2 4-4.3" stroke="#6d28d9" strokeWidth="2.2" fill="none" strokeLinecap="round" strokeLinejoin="round" />
      </svg>
      <span className="text-lg tracking-tight">Secure<span className={light ? 'text-emerald-300' : 'text-brand-600'}>Pay</span></span>
    </span>
  );
}

export function PreferenceControls({ compact = false }) {
  const { language, setLanguage, theme, toggleTheme, t } = usePreferences();
  const id = useId(); // rendered more than once (desktop header and mobile bar), so ids must be unique
  return (
    <div className="flex items-center gap-1">
      <label className="sr-only" htmlFor={id}>{t('top.language')}</label>
      <div className="relative">
        <Icon name="globe" className="pointer-events-none absolute left-2 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
        <select id={id} value={language} onChange={(e) => setLanguage(e.target.value)}
                className={`appearance-none rounded-full border border-slate-200 bg-surface py-1.5 pl-7 pr-3 text-sm text-slate-700 hover:bg-slate-50 ${compact ? 'w-24' : ''}`}>
          {LANGUAGES.map((l) => <option key={l.code} value={l.code}>{l.label}</option>)}
        </select>
      </div>
      <button onClick={toggleTheme} className="rounded-full border border-slate-200 bg-surface p-1.5 text-slate-600 hover:bg-slate-50"
              aria-label={t('top.theme')} title={t('top.theme')}>
        <Icon name={theme === 'dark' ? 'sun' : 'moon'} className="h-5 w-5" />
      </button>
    </div>
  );
}

function UserMenu({ admin }) {
  const { user, logout } = useAuth();
  const { t } = usePreferences();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const ref = useRef(null);

  useEffect(() => {
    const onClick = (e) => ref.current && !ref.current.contains(e.target) && setOpen(false);
    document.addEventListener('mousedown', onClick);
    return () => document.removeEventListener('mousedown', onClick);
  }, []);

  return (
    <div className="relative" ref={ref}>
      <button onClick={() => setOpen(!open)} aria-expanded={open} aria-haspopup="menu"
              className="flex items-center gap-2 rounded-full p-1 pr-2 hover:bg-slate-100">
        <span className="brand-gradient flex h-8 w-8 items-center justify-center rounded-full text-xs font-bold text-white">{initials(user?.fullName)}</span>
        <span className="hidden max-w-32 truncate text-sm font-medium text-slate-700 md:inline">{user?.fullName}</span>
      </button>
      {open && (
        <div role="menu" className="absolute right-0 z-40 mt-2 w-64 rounded-2xl border border-slate-200 bg-surface p-1.5 shadow-xl animate-in">
          <div className="border-b border-slate-100 px-3 py-2">
            <p className="truncate text-sm font-semibold text-slate-900">{user?.fullName}</p>
            <p className="truncate text-xs text-slate-500">{user?.payId || user?.email}</p>
          </div>
          {!admin && (
            <Link to="/app/security" role="menuitem" onClick={() => setOpen(false)}
                  className="flex items-center gap-2 rounded-lg px-3 py-2 text-sm text-slate-700 hover:bg-slate-50">
              <Icon name="shield" className="h-4 w-4" /> {t('nav.security')}
            </Link>
          )}
          <button role="menuitem" onClick={async () => { await logout(); navigate('/login'); }}
                  className="flex w-full items-center gap-2 rounded-lg px-3 py-2 text-sm text-rose-700 hover:bg-rose-50">
            <Icon name="logout" className="h-4 w-4" /> {t('top.signout')}
          </button>
        </div>
      )}
    </div>
  );
}

function LiveStatus() {
  const { t } = usePreferences();
  const connected = useLiveStatus();
  return (
    <span role="status" title={t(connected ? 'top.live.on' : 'top.live.off')}
          className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium ${connected ? 'bg-emerald-50 text-emerald-800' : 'bg-slate-100 text-slate-600'}`}>
      <span className={`h-2 w-2 rounded-full ${connected ? 'bg-secure animate-pulse-dot' : 'bg-slate-400'}`} />
      {t(connected ? 'top.live' : 'top.connecting')}
    </span>
  );
}

export default function Layout({ admin = false }) {
  const { user } = useAuth();
  const { t } = usePreferences();
  const location = useLocation();
  const [counts, setCounts] = useState({ alerts: 0, requests: 0 });
  const [open, setOpen] = useState(false);
  const nav = admin ? adminNav : customerNav;
  // Close the mobile menu whenever the route changes (adjusting state during render, not in an effect).
  const [shownPath, setShownPath] = useState(location.pathname);
  if (shownPath !== location.pathname) {
    setShownPath(location.pathname);
    setOpen(false);
  }

  const loadCounts = useCallback(() => (admin ? null : Promise.all([
    api('/alerts/unread-count').then((r) => setCounts((c) => ({ ...c, alerts: r.count }))).catch(() => {}),
    api('/pay/requests').then((r) => setCounts((c) => ({ ...c, requests: r.pendingIncoming }))).catch(() => {}),
  ])), [admin]);
  useEffect(() => { loadCounts(); }, [location.pathname, loadCounts]);
  useLive(['alerts', 'requests'], loadCounts);

  useEffect(() => {
    if (!open) return undefined;
    const onKey = (e) => e.key === 'Escape' && setOpen(false);
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open]);

  const linkClass = ({ isActive }) =>
    `flex items-center gap-3 rounded-xl px-3 py-2 text-sm font-medium transition-colors ${
      isActive ? 'bg-brand-50 text-brand-700' : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
    }`;

  const sidebar = (
    <nav className="flex-1 space-y-5 overflow-y-auto px-3 pb-6" aria-label="Main">
      {nav.map((section) => (
        <div key={section.group}>
          <p className="px-3 pb-1.5 text-[11px] font-semibold uppercase tracking-wider text-slate-400">{t(section.group)}</p>
          <div className="space-y-0.5">
            {section.items.map((item) => (
              <NavLink key={item.to} to={item.to} end={item.end} className={linkClass}>
                <Icon name={item.icon} className="h-[18px] w-[18px] shrink-0" />
                <span className="flex-1 truncate">{t(item.key)}</span>
                {item.badge && counts[item.badge] > 0 && (
                  <span className="rounded-full bg-rose-600 px-1.5 text-[11px] font-semibold text-white">{counts[item.badge] > 99 ? '99+' : counts[item.badge]}</span>
                )}
              </NavLink>
            ))}
          </div>
        </div>
      ))}
    </nav>
  );

  const shield = (
    <div className="mx-3 mb-3 rounded-2xl bg-emerald-50 p-3">
      <p className="flex items-center gap-2 text-sm font-semibold text-emerald-800">
        <span className="h-2 w-2 rounded-full bg-secure animate-pulse-dot" /> {admin ? 'Fraud engine online' : 'Fraud Shield is on'}
      </p>
      <p className="mt-0.5 text-xs text-emerald-700">Every payment is checked by rules, your spending pattern and our ML model.</p>
    </div>
  );

  return (
    <div className="min-h-screen md:flex">
      <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:z-50 focus:rounded focus:bg-surface focus:px-3 focus:py-2">
        Skip to content
      </a>
      <aside className="sticky top-0 hidden h-screen w-64 shrink-0 flex-col border-r border-slate-200 bg-surface md:flex">
        <div className="px-6 pt-5 pb-4"><Logo /></div>
        {admin && <p className="mx-6 mb-3 rounded-lg bg-violet-50 px-2 py-1 text-center text-xs font-semibold text-violet-700">Fraud operations</p>}
        {sidebar}
        {shield}
      </aside>

      {open && (
        <div className="fixed inset-0 z-50 md:hidden" role="dialog" aria-modal="true">
          <div className="absolute inset-0 bg-slate-900/50 animate-in" onClick={() => setOpen(false)} />
          <aside className="absolute inset-y-0 left-0 flex w-72 flex-col bg-surface shadow-2xl animate-slide">
            <div className="flex items-center justify-between px-5 py-4">
              <Logo />
              <button onClick={() => setOpen(false)} className="rounded-lg p-1 text-slate-500 hover:bg-slate-100" aria-label="Close menu"><Icon name="x" /></button>
            </div>
            {sidebar}
            {shield}
          </aside>
        </div>
      )}

      <div className="min-w-0 flex-1">
        <DemoBanner />
        <header className="sticky top-0 z-30 flex items-center justify-between gap-3 border-b border-slate-200/70 bg-surface/80 px-4 py-2.5 backdrop-blur md:px-8">
          <div className="flex items-center gap-3">
            <button className="rounded-lg p-1.5 text-slate-600 hover:bg-slate-100 md:hidden" onClick={() => setOpen(true)} aria-label="Open menu">
              <Icon name="menu" />
            </button>
            <span className="md:hidden"><Logo /></span>
            <span className="hidden items-center gap-1.5 rounded-full bg-amber-50 px-3 py-1 text-xs font-medium text-amber-800 lg:inline-flex">
              <Icon name="info" className="h-3.5 w-3.5" /> {t('top.simulation')}
            </span>
          </div>
          <div className="flex items-center gap-2">
            <LiveStatus />
            <div className="hidden sm:block"><PreferenceControls /></div>
            {!admin && (
              <Link to="/app/notifications" className="relative rounded-full p-2 text-slate-600 hover:bg-slate-100" aria-label={`${t('nav.notifications')} (${counts.alerts})`}>
                <Icon name="bell" />
                {counts.alerts > 0 && <span className="absolute right-1.5 top-1.5 h-2 w-2 rounded-full bg-rose-600 ring-2 ring-surface" />}
              </Link>
            )}
            {user && <UserMenu admin={admin} />}
          </div>
        </header>
        <div className="border-b border-slate-200 bg-surface px-4 py-2 sm:hidden"><PreferenceControls compact /></div>
        <main id="main" className={`mx-auto max-w-6xl px-4 py-6 md:px-8 md:py-8 animate-in ${admin ? '' : 'pb-28 md:pb-8'}`} key={location.pathname}>
          <ErrorBoundary><Outlet /></ErrorBoundary>
        </main>
      </div>

      {!admin && (
        <nav className="fixed inset-x-0 bottom-0 z-40 border-t border-slate-200 bg-surface/95 pb-[env(safe-area-inset-bottom)] backdrop-blur md:hidden" aria-label="Quick">
          <ul className="grid grid-cols-5">
            {tabs.map((tab) => (
              <li key={tab.to} className="flex justify-center">
                <NavLink to={tab.to} end={tab.end}
                         className={({ isActive }) => `flex flex-col items-center gap-0.5 px-2 py-2 text-[11px] font-medium ${isActive ? 'text-brand-600' : 'text-slate-500'}`}>
                  {tab.primary ? (
                    <span className="brand-gradient -mt-7 flex h-14 w-14 items-center justify-center rounded-full text-white shadow-lg shadow-indigo-500/40 ring-4 ring-surface">
                      <Icon name={tab.icon} className="h-6 w-6" />
                    </span>
                  ) : <Icon name={tab.icon} className="h-5 w-5" />}
                  {t(tab.key)}
                </NavLink>
              </li>
            ))}
          </ul>
        </nav>
      )}
    </div>
  );
}
