import { useEffect, useState } from 'react';
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext.jsx';
import { api } from '../services/api.js';

const customerNav = [
  { to: '/app', label: 'Dashboard', end: true },
  { to: '/app/accounts', label: 'Accounts' },
  { to: '/app/send', label: 'Send money' },
  { to: '/app/beneficiaries', label: 'Beneficiaries' },
  { to: '/app/transactions', label: 'Transactions' },
  { to: '/app/notifications', label: 'Notifications', badge: true },
  { to: '/app/security', label: 'Security' },
];

const adminNav = [
  { to: '/admin', label: 'Overview', end: true },
  { to: '/admin/review', label: 'Review queue' },
  { to: '/admin/transactions', label: 'Transactions' },
  { to: '/admin/customers', label: 'Customers' },
  { to: '/admin/rules', label: 'Fraud rules' },
  { to: '/admin/audit', label: 'Audit log' },
];

export function Logo({ className = '' }) {
  return (
    <span className={`inline-flex items-center gap-2 font-semibold text-slate-900 ${className}`}>
      <svg viewBox="0 0 32 32" className="h-7 w-7" aria-hidden="true">
        <path d="M16 2 4 7v8c0 7.5 5.1 13.4 12 15 6.9-1.6 12-7.5 12-15V7z" fill="#0f766e" />
        <path d="m11 16 3.5 3.5L21.5 12" stroke="#fff" strokeWidth="2.5" fill="none" strokeLinecap="round" strokeLinejoin="round" />
      </svg>
      SecurePay
    </span>
  );
}

export default function Layout({ admin = false }) {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [unread, setUnread] = useState(0);
  const [open, setOpen] = useState(false);
  const nav = admin ? adminNav : customerNav;

  useEffect(() => {
    setOpen(false);
    if (!admin) api('/alerts/unread-count').then((r) => setUnread(r.count)).catch(() => {});
  }, [location.pathname, admin]);

  const linkClass = ({ isActive }) =>
    `flex items-center justify-between rounded-lg px-3 py-2 text-sm font-medium ${
      isActive ? 'bg-brand-50 text-brand-800' : 'text-slate-600 hover:bg-slate-100'
    }`;

  return (
    <div className="min-h-screen md:flex">
      <aside className={`${open ? 'block' : 'hidden'} border-b border-slate-200 bg-white md:block md:min-h-screen md:w-60 md:shrink-0 md:border-b-0 md:border-r`}>
        <div className="hidden px-5 py-5 md:block"><Logo /></div>
        {admin && <p className="px-5 pb-2 text-xs font-semibold uppercase tracking-wide text-slate-400">Fraud operations</p>}
        <nav className="space-y-1 px-3 pb-4">
          {nav.map((item) => (
            <NavLink key={item.to} to={item.to} end={item.end} className={linkClass}>
              {item.label}
              {item.badge && unread > 0 && (
                <span className="rounded-full bg-rose-600 px-2 text-xs text-white">{unread}</span>
              )}
            </NavLink>
          ))}
        </nav>
      </aside>
      <div className="flex-1">
        <header className="flex items-center justify-between border-b border-slate-200 bg-white px-4 py-3 md:px-8">
          <div className="flex items-center gap-3">
            <button className="rounded-md border border-slate-300 px-2 py-1 text-sm md:hidden" onClick={() => setOpen(!open)}>
              Menu
            </button>
            <span className="md:hidden"><Logo /></span>
            <span className="hidden text-sm text-slate-500 md:inline">
              Simulation only &middot; all money is virtual
            </span>
          </div>
          <div className="flex items-center gap-3 text-sm">
            <span className="hidden text-slate-600 sm:inline">{user?.fullName}</span>
            <button
              className="rounded-lg border border-slate-300 px-3 py-1.5 text-slate-700 hover:bg-slate-50"
              onClick={() => {
                logout();
                navigate('/login');
              }}
            >
              Sign out
            </button>
          </div>
        </header>
        <main className="mx-auto max-w-6xl px-4 py-6 md:px-8 md:py-8">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
