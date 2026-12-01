import Icon from './icons.jsx';

/**
 * An illustrative phone showing the SecurePay app: balance card, quick actions and a scam warning on a
 * money request. Pure decoration for the public pages (aria-hidden), not live data.
 */
export default function PhoneMockup({ className = '' }) {
  return (
    <div className={`relative mx-auto w-[280px] ${className}`} aria-hidden="true">
      <div className="rounded-[2.6rem] bg-slate-900 p-3 shadow-2xl shadow-indigo-900/40 ring-1 ring-white/10">
        <div className="relative overflow-hidden rounded-[2rem] bg-[#f5f6fb]">
          <div className="absolute left-1/2 top-2 z-10 h-5 w-24 -translate-x-1/2 rounded-full bg-slate-900" />
          {/* App header */}
          <div className="brand-gradient px-4 pb-6 pt-10 text-white">
            <p className="text-[11px] text-indigo-100">Hello,</p>
            <p className="text-sm font-bold">Asha Verma</p>
            <span className="mt-2 inline-flex items-center gap-1 rounded-full bg-white/15 px-2 py-0.5 text-[10px]">asha@securepay</span>
            <div className="mt-3 flex items-center gap-1.5 text-[10px] text-emerald-100">
              <span className="h-1.5 w-1.5 rounded-full bg-emerald-300" /> Fraud Shield on
            </div>
          </div>
          {/* Quick actions */}
          <div className="-mt-4 mx-3 grid grid-cols-4 gap-2 rounded-2xl bg-white p-3 shadow">
            {[['qr', 'Scan', 'bg-indigo-100 text-indigo-700'], ['users', 'Pay', 'bg-violet-100 text-violet-700'],
              ['phone', 'Mobile', 'bg-sky-100 text-sky-700'], ['receipt', 'Bills', 'bg-rose-100 text-rose-700']].map(([i, l, c]) => (
              <div key={l} className="flex flex-col items-center gap-1">
                <span className={`flex h-8 w-8 items-center justify-center rounded-xl ${c}`}><Icon name={i} className="h-4 w-4" /></span>
                <span className="text-[9px] font-medium text-slate-600">{l}</span>
              </div>
            ))}
          </div>
          {/* Scam warning on a request */}
          <div className="mx-3 mt-3 rounded-2xl border border-rose-200 bg-rose-50 p-3">
            <div className="flex items-center gap-2">
              <span className="flex h-7 w-7 items-center justify-center rounded-full bg-rose-100 text-[10px] font-bold text-rose-700 ring-2 ring-rose-400">LP</span>
              <div className="flex-1">
                <p className="text-[10px] font-semibold text-slate-800">Lucky Prize Desk requested</p>
                <p className="text-[9px] text-rose-700">Reported as a scammer by 2 customers</p>
              </div>
              <span className="text-xs font-bold text-slate-900">₹499</span>
            </div>
            <div className="mt-2 grid grid-cols-2 gap-1.5">
              <span className="rounded-lg bg-white py-1 text-center text-[9px] font-semibold text-slate-600">Decline</span>
              <span className="rounded-lg bg-rose-600 py-1 text-center text-[9px] font-semibold text-white">Block & report</span>
            </div>
          </div>
          {/* Recent payment */}
          <div className="mx-3 my-3 rounded-2xl bg-white p-3 shadow-sm">
            <div className="flex items-center gap-2">
              <span className="flex h-7 w-7 items-center justify-center rounded-full bg-emerald-100 text-[10px] font-bold text-emerald-700">RK</span>
              <div className="flex-1">
                <p className="text-[10px] font-semibold text-slate-800">Paid Ravi Kumar</p>
                <p className="text-[9px] text-slate-500">Risk score 08 · approved</p>
              </div>
              <span className="text-xs font-bold text-slate-900">₹250</span>
            </div>
          </div>
        </div>
      </div>
      {/* Floating badges */}
      <div className="absolute -left-16 top-[22rem] hidden rounded-2xl bg-white px-3 py-2 shadow-xl sm:block">
        <p className="flex items-center gap-1.5 text-xs font-semibold text-emerald-700"><Icon name="check" className="h-4 w-4" /> ₹1,200 sent</p>
        <p className="text-[10px] text-slate-500">in 0.3 seconds</p>
      </div>
      <div className="absolute -right-16 bottom-24 hidden rounded-2xl bg-white px-3 py-2 shadow-xl sm:block">
        <p className="flex items-center gap-1.5 text-xs font-semibold text-rose-700"><Icon name="shield" className="h-4 w-4" /> Scam blocked</p>
        <p className="text-[10px] text-slate-500">score 92 / 100</p>
      </div>
    </div>
  );
}
