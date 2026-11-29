import { useEffect, useId, useRef, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext.jsx';
import { LANGUAGES, usePreferences } from '../context/Preferences.jsx';
import { api } from '../services/api.js';
import Icon from './icons.jsx';

const customerNav = [
  { group: 'nav.group.money', items: [
    { to: '/app', key: 'nav.dashboard', icon: 'home', end: true },
    { to: '/app/accounts', key: 'nav.accounts', icon: 'wallet' },
    { to: '/app/transactions', key: 'nav.transactions', icon: 'list' },
  ] },
  { group: 'nav.group.pay', items: [
    { to: '/app/send', key: 'nav.send', icon: 'send' },
    { to: '/app/payments', key: 'nav.payments', icon: 'receipt' },
    { to: '/app/qr', key: 'nav.qr', icon: 'qr' },
    { to: '/app/cards', key: 'nav.cards', icon: 'card' },
    { to: '/app/schedules', key: 'nav.schedules', icon: 'calendar' },
    { to: '/app/beneficiaries', key: 'nav.beneficiaries', icon: 'users' },
  ] },
  { group: 'nav.group.plan', items: [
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

export function Logo({ className = '' }) {
  // Each logo needs its own gradient id: a shared id breaks when the first copy sits in a hidden element.
  const gradientId = `logo-${useId().replace(/:/g, '')}`;
  return (
    <span className={`inline-flex items-center gap-2 font-semibold text-slate-900 ${className}`}>
      <svg viewBox="0 0 32 32" className="h-8 w-8" aria-hidden="true">
        <defs>
          <linearGradient id={gradientId} x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" stopColor="#22d3ee" />
            <stop offset="1" stopColor="#22c55e" />
          </linearGradient>
        </defs>
        <path d="M16 2 4 7v8c0 7.5 5.1 13.4 12 15 6.9-1.6 12-7.5 12-15V7z" fill={`url(#${gradientId})`} />
        <rect x="11" y="13.5" width="10" height="8" rx="1.5" fill="#03141b" />
        <path d="M13 13.5v-2a3 3 0 0 1 6 0v2" stroke="#03141b" strokeWidth="2" fill="none" />
        <circle cx="16" cy="17.5" r="1.3" fill="#22d3ee" />
      </svg>
      <span className="text-lg tracking-tight">
        Secure<span className="text-neon">Pay</span>
      </span>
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
                className={`appearance-none rounded-lg border border-slate-200 bg-surface py-1.5 pl-7 pr-2 text-sm text-slate-700 hover:bg-slate-50 ${compact ? 'w-20' : ''}`}>
          {LANGUAGES.map((l) => <option key={l.code} value={l.code}>{l.label}</option>)}
        </select>
      </div>
      <button onClick={toggleTheme} className="rounded-lg border border-slate-200 bg-surface p-1.5 text-slate-600 hover:bg-slate-50"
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

  const initials = (user?.fullName || '?').split(' ').map((p) => p[0]).slice(0, 2).join('').toUpperCase();
  return (
    <div className="relative" ref={ref}>
      <button onClick={() => setOpen(!open)} aria-expanded={open} aria-haspopup="menu"
              className="flex items-center gap-2 rounded-lg p-1 pr-2 hover:bg-slate-100">
        <span className="flex h-8 w-8 items-center justify-center rounded-full bg-primary font-mono text-xs font-bold text-primary-fg">{initials}</span>
        <span className="hidden max-w-32 truncate text-sm font-medium text-slate-700 md:inline">{user?.fullName}</span>
      </button>
      {open && (
        <div role="menu" className="absolute right-0 z-40 mt-2 w-56 rounded-xl border border-slate-200 bg-surface p-1 shadow-xl animate-in">
          <div className="border-b border-slate-100 px-3 py-2">
            <p className="truncate text-sm font-medium text-slate-900">{user?.fullName}</p>
            <p className="truncate text-xs text-slate-500">{user?.email}</p>
          </div>
          {!admin && (
            <Link to="/app/security" role="menuitem" onClick={() => setOpen(false)}
                  className="flex items-center gap-2 rounded-lg px-3 py-2 text-sm text-slate-700 hover:bg-slate-50">
              <Icon name="shield" className="h-4 w-4" /> {t('nav.security')}
            </Link>
          )}
          <button role="menuitem" onClick={() => { logout(); navigate('/login'); }}
                  className="flex w-full items-center gap-2 rounded-lg px-3 py-2 text-sm text-rose-700 hover:bg-rose-50">
            <Icon name="logout" className="h-4 w-4" /> {t('top.signout')}
          </button>
        </div>
      )}
    </div>
  );
}

export default function Layout({ admin = false }) {
  const { user } = useAuth();
  const { t } = usePreferences();
  const location = useLocation();
  const [unread, setUnread] = useState(0);
  const [open, setOpen] = useState(false);
  const nav = admin ? adminNav : customerNav;

  useEffect(() => {
    setOpen(false);
    if (!admin) api('/alerts/unread-count').then((r) => setUnread(r.count)).catch(() => {});
  }, [location.pathname, admin]);

  useEffect(() => {
    if (!open) return undefined;
    const onKey = (e) => e.key === 'Escape' && setOpen(false);
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open]);

  const linkClass = ({ isActive }) =>
    `group relative flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium transition-colors ${
      isActive
        ? 'bg-brand-50 text-brand-800 before:absolute before:inset-y-1.5 before:left-0 before:w-0.5 before:rounded-full before:bg-neon before:shadow-[0_0_8px_var(--color-neon)]'
        : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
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
                {item.badge === 'alerts' && unread > 0 && (
                  <span className="rounded-full bg-rose-600 px-1.5 text-[11px] font-semibold text-white">{unread > 99 ? '99+' : unread}</span>
                )}
              </NavLink>
            ))}
          </div>
        </div>
      ))}
    </nav>
  );

  return (
    <div className="min-h-screen md:flex">
      <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:z-50 focus:rounded focus:bg-surface focus:px-3 focus:py-2">
        Skip to content
      </a>
      <aside className="sticky top-0 hidden h-screen w-64 shrink-0 flex-col border-r border-slate-200 bg-surface md:flex">
        <div className="px-6 pt-5 pb-1"><Logo /></div>
        <p className="mb-4 px-6 font-mono text-[10px] uppercase tracking-[0.2em] text-slate-400">
          {admin ? '// security operations' : '// protected banking'}
        </p>
        {sidebar}
        <div className="border-t border-slate-200 px-6 py-3 font-mono text-[10px] text-slate-400">
          <p className="flex items-center gap-1.5"><span className="h-1.5 w-1.5 rounded-full bg-secure animate-pulse-dot" /> ENGINE ONLINE</p>
          <p className="mt-0.5">rules · behaviour · ml</p>
        </div>
      </aside>

      {open && (
        <div className="fixed inset-0 z-40 md:hidden" role="dialog" aria-modal="true">
          <div className="absolute inset-0 bg-slate-900/50 animate-in" onClick={() => setOpen(false)} />
          <aside className="absolute inset-y-0 left-0 flex w-72 flex-col bg-surface shadow-2xl animate-slide">
            <div className="flex items-center justify-between px-5 py-4">
              <Logo />
              <button onClick={() => setOpen(false)} className="rounded-lg p-1 text-slate-500 hover:bg-slate-100" aria-label="Close menu"><Icon name="x" /></button>
            </div>
            {sidebar}
          </aside>
        </div>
      )}

      <div className="min-w-0 flex-1">
        <header className="sticky top-0 z-30 flex items-center justify-between gap-3 border-b border-slate-200 bg-surface/90 px-4 py-2.5 backdrop-blur md:px-8">
          <div className="flex items-center gap-3">
            <button className="rounded-lg p-1.5 text-slate-600 hover:bg-slate-100 md:hidden" onClick={() => setOpen(true)} aria-label="Open menu">
              <Icon name="menu" />
            </button>
            <span className="md:hidden"><Logo /></span>
            <span className="hidden items-center gap-2 rounded-full border border-emerald-200 bg-emerald-50 px-3 py-1 font-mono text-[11px] font-medium text-emerald-700 md:inline-flex"
                  title="Your session is signed and checked on every request">
              <span className="h-1.5 w-1.5 rounded-full bg-secure animate-pulse-dot" /> SECURE SESSION
            </span>
            <span className="hidden items-center gap-1.5 font-mono text-[11px] text-slate-400 lg:inline-flex">
              <Icon name="info" className="h-3.5 w-3.5" /> {t('top.simulation')}
            </span>
          </div>
          <div className="flex items-center gap-2">
            <div className="hidden sm:block"><PreferenceControls /></div>
            {!admin && (
              <Link to="/app/notifications" className="relative rounded-lg p-1.5 text-slate-600 hover:bg-slate-100" aria-label={`${t('nav.notifications')} (${unread})`}>
                <Icon name="bell" />
                {unread > 0 && <span className="absolute right-1 top-1 h-2 w-2 rounded-full bg-rose-600 ring-2 ring-white" />}
              </Link>
            )}
            {user && <UserMenu admin={admin} />}
          </div>
        </header>
        <div className="border-b border-slate-200 bg-surface px-4 py-2 sm:hidden"><PreferenceControls compact /></div>
        <main id="main" className="mx-auto max-w-6xl px-4 py-6 md:px-8 md:py-8 animate-in" key={location.pathname}>
          <Outlet />
        </main>
      </div>
    </div>
  );
}
