// Decorative "security console" pieces for the public pages. Everything shown here is illustrative demo
// output (labelled as such), not live customer data.
import { useEffect, useState } from 'react';

const FEED = [
  ['ok', 'TXN 8F2A·1C  ₹1,200 → known payee       score 08  APPROVED'],
  ['info', 'DEVICE  new browser fingerprint seen       +15  monitoring'],
  ['warn', 'TXN 3B91·7E  ₹9,500 → new recipient      score 45  OTP SENT'],
  ['ok', 'OTP     verified on device d41f…         trust  GRANTED'],
  ['crit', 'TXN 77C0·A2  ₹90,000 → new acct @02:14  score 92  DECLINED'],
  ['warn', 'GRAPH   A→B→C→A loop within 24h          +20  FLAGGED'],
  ['info', 'ML      lightgbm p(fraud)=0.83           +25  top: amount'],
  ['ok', 'LEDGER  Σdebits = Σcredits              recon  BALANCED'],
  ['warn', 'VELOCITY 5 payments / 10 min           +15  ESCALATED'],
  ['ok', 'CASE    CASE-7KQ2 resolved              false positive'],
];

const tone = {
  ok: 'text-emerald-400',
  info: 'text-cyan-300',
  warn: 'text-amber-300',
  crit: 'text-rose-400',
};

/** A terminal window that keeps printing simulated risk-engine events. */
export function TerminalFeed({ lines = 7, className = '' }) {
  const [start, setStart] = useState(0);
  useEffect(() => {
    const id = setInterval(() => setStart((s) => (s + 1) % FEED.length), 1800);
    return () => clearInterval(id);
  }, []);
  const visible = Array.from({ length: lines }, (_, i) => FEED[(start + i) % FEED.length]);

  return (
    <div className={`overflow-hidden rounded-xl border border-cyan-400/20 bg-[#030a12]/90 font-mono text-[11px] leading-relaxed shadow-[0_0_40px_-12px_rgb(34_211_238/0.5)] backdrop-blur ${className}`}
         aria-label="Illustrative risk engine log" role="img">
      <div className="flex items-center gap-1.5 border-b border-cyan-400/15 px-3 py-2">
        <span className="h-2.5 w-2.5 rounded-full bg-rose-500/80" />
        <span className="h-2.5 w-2.5 rounded-full bg-amber-400/80" />
        <span className="h-2.5 w-2.5 rounded-full bg-emerald-400/80" />
        <span className="ml-2 text-[10px] uppercase tracking-widest text-cyan-200/60">risk-engine :: live demo feed</span>
      </div>
      <ul className="space-y-1 p-3">
        {visible.map(([level, text], i) => (
          <li key={`${start}-${i}`} className={`truncate ${tone[level]} ${i === lines - 1 ? 'animate-in' : ''}`}>
            <span className="text-cyan-200/40">{'>'} </span>{text}
          </li>
        ))}
        <li className="text-cyan-300"><span className="text-cyan-200/40">{'>'} </span><span className="animate-blink">▌</span></li>
      </ul>
    </div>
  );
}

/** Shield emblem with a rotating radar sweep. */
export function RadarShield({ size = 260 }) {
  return (
    <div className="relative" style={{ width: size, height: size }} aria-hidden="true">
      <div className="absolute inset-0 rounded-full border border-cyan-400/20" />
      <div className="absolute inset-[14%] rounded-full border border-cyan-400/15" />
      <div className="absolute inset-[30%] rounded-full border border-cyan-400/10" />
      <div className="absolute inset-0 overflow-hidden rounded-full">
        <div className="absolute inset-0 animate-sweep rounded-full"
             style={{ background: 'conic-gradient(from 0deg, rgb(34 211 238 / 0.35), rgb(34 211 238 / 0) 70deg, transparent 360deg)' }} />
      </div>
      {[[22, 30, 'bg-emerald-400'], [70, 24, 'bg-cyan-300'], [64, 72, 'bg-rose-400'], [30, 68, 'bg-amber-300']].map(([x, y, c]) => (
        <span key={`${x}-${y}`} className={`absolute h-1.5 w-1.5 rounded-full ${c} shadow-[0_0_10px_currentColor] animate-pulse`}
              style={{ left: `${x}%`, top: `${y}%` }} />
      ))}
      <svg viewBox="0 0 32 32" className="absolute left-1/2 top-1/2 h-[38%] w-[38%] -translate-x-1/2 -translate-y-1/2 drop-shadow-[0_0_18px_rgb(34_211_238/0.6)]">
        <defs>
          <linearGradient id="radar-shield" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" stopColor="#22d3ee" />
            <stop offset="1" stopColor="#22c55e" />
          </linearGradient>
        </defs>
        <path d="M16 2 4 7v8c0 7.5 5.1 13.4 12 15 6.9-1.6 12-7.5 12-15V7z" fill="url(#radar-shield)" />
        <rect x="11" y="13.5" width="10" height="8" rx="1.5" fill="#03141b" />
        <path d="M13 13.5v-2a3 3 0 0 1 6 0v2" stroke="#03141b" strokeWidth="2" fill="none" />
        <circle cx="16" cy="17.5" r="1.3" fill="#22d3ee" />
      </svg>
    </div>
  );
}
