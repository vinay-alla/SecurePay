import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { openLiveStream } from '../services/live.js';
import { useAuth } from './AuthContext.jsx';
import { useFeedback } from './Feedback.jsx';

const LiveContext = createContext({ connected: false, subscribe: () => () => {} });

const FALLBACK_POLL = 30_000;
const HIDDEN_LIMIT = 30_000; // plain HTTP allows ~6 connections per site, so background tabs give theirs back
const SETTLE = 150; // one payment changes several things at once: wait for them, then reload once
const MIN_GAP = 1000;

// Alerts about something someone else did. The rest answer the customer's own click, which the page already shows.
const TOASTS = {
  MONEY_RECEIVED: 'success', MONEY_REQUEST: 'info', REQUEST_DECLINED: 'info', SUPPORT_REPLY: 'info',
  TRANSACTION_APPROVED: 'success', TRANSACTION_REJECTED: 'error', TRANSACTION_REVERSED: 'info',
  NEW_DEVICE_LOGIN: 'error', DISPUTE_RESOLVED: 'info', VERIFICATION_EXPIRED: 'info', REQUEST_PAID: 'success',
  // Security events, always worth interrupting for, even when they come from this customer's other browser.
  SESSION_COPIED: 'error', ACCOUNT_LOCKED: 'error', PIN_LOCKED: 'error', FAILED_LOGINS: 'error', PASSWORD_CHANGED: 'info',
};

/** Holds the one live connection per tab. Without it (asleep server, strict proxy) pages reload every 30 seconds. */
export function LiveProvider({ children }) {
  const { user } = useAuth();
  const { toast } = useFeedback();
  const userId = user?.id;
  const [connected, setConnected] = useState(false);
  const [subscribers] = useState(() => new Set());

  useEffect(() => {
    if (!userId) return undefined;
    const announce = (topic) => subscribers.forEach((notify) => notify(topic));
    const started = Date.now();
    let up = false;
    let first = true;
    const connect = () => openLiveStream({
      onReady: () => {
        up = true;
        setConnected(true);
        // Anything could have changed while disconnected (or during a slow first connection), so reload.
        if (!first || Date.now() - started > 2000) announce('*');
        first = false;
      },
      onChange: ({ topic, alert }) => {
        if (alert && TOASTS[alert.type]) toast(alert.message, TOASTS[alert.type]);
        announce(topic);
      },
      onDown: () => {
        up = false;
        setConnected(false);
      },
    });
    let close = connect();
    let pause = null;
    const onVisibility = () => {
      clearTimeout(pause);
      if (document.hidden) {
        pause = setTimeout(() => { close?.(); close = null; up = false; setConnected(false); }, HIDDEN_LIMIT);
      } else if (!close) {
        close = connect(); // onReady then reloads whatever changed in the meantime
      }
    };
    document.addEventListener('visibilitychange', onVisibility);
    const poll = setInterval(() => { if (!up && !document.hidden) announce('*'); }, FALLBACK_POLL);
    return () => {
      document.removeEventListener('visibilitychange', onVisibility);
      clearTimeout(pause);
      close?.();
      clearInterval(poll);
      setConnected(false);
    };
  }, [userId, subscribers, toast]);

  // Must keep its identity when `connected` changes: re-subscribing would cancel a reload that is about to run.
  const subscribe = useCallback((notify) => {
    subscribers.add(notify);
    return () => subscribers.delete(notify);
  }, [subscribers]);
  const value = useMemo(() => ({ connected, subscribe }), [connected, subscribe]);
  return <LiveContext.Provider value={value}>{children}</LiveContext.Provider>;
}

export const useLiveStatus = () => useContext(LiveContext).connected;

/**
 * Reloads a page's data when one of the topics changes: useLive(['transactions'], load).
 * Calls load(true); "true" means a background reload, whose errors should not replace what is on screen.
 * Never overlaps reloads and runs at most one per second, however many updates arrive.
 */
export function useLive(topics, load) {
  const { subscribe } = useContext(LiveContext);
  const latest = useRef(load);
  useLayoutEffect(() => { latest.current = load; });
  const key = topics.join();

  useEffect(() => {
    const wanted = key.split(',');
    let timer = null;
    let running = false;
    let again = false;
    let stopped = false;
    let last = 0;
    const schedule = () => {
      if (running) { again = true; return; }
      if (timer) return;
      timer = setTimeout(async () => {
        timer = null;
        running = true;
        last = Date.now();
        try {
          await latest.current(true);
        } catch {
          // background reload: keep showing the current data
        }
        running = false;
        if (again && !stopped) { again = false; schedule(); }
      }, Math.max(SETTLE, last + MIN_GAP - Date.now()));
    };
    const unsubscribe = subscribe((topic) => { if (topic === '*' || wanted.includes(topic)) schedule(); });
    return () => {
      stopped = true;
      clearTimeout(timer);
      unsubscribe();
    };
  }, [key, subscribe]);
}
