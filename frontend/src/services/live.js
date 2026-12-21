// Live updates: one long-lived request to /api/live that the server writes Server-Sent Events to.
// Read with fetch instead of EventSource so the token travels in a header, never in a URL.

import { refreshSession, session } from './api.js';

const QUIET_LIMIT = 60_000; // the server writes at least every 20 s; longer silence means the connection is dead
const MAX_DELAY = 15_000;

/** Splits buffered text into complete events; `rest` is the unfinished tail to keep for the next chunk. */
export function parseEvents(buffer) {
  const blocks = buffer.replace(/\r\n/g, '\n').split('\n\n');
  const rest = blocks.pop();
  const events = [];
  for (const block of blocks) {
    let name = 'message';
    const data = [];
    for (const line of block.split('\n')) {
      if (line.startsWith('event:')) name = line.slice(6).trim();
      else if (line.startsWith('data:')) data.push(line.slice(5).trimStart());
    }
    if (data.length) events.push({ name, data: JSON.parse(data.join('\n')) }); // keep-alive comments have no data
  }
  return { events, rest };
}

const sleep = (ms, signal) => new Promise((resolve) => {
  const timer = setTimeout(resolve, ms);
  signal.addEventListener('abort', () => { clearTimeout(timer); resolve(); }, { once: true });
});

/**
 * Keeps a stream open until the returned function is called, reconnecting with growing, randomised delays.
 * onReady runs on every (re)connection, onChange({topic, alert}) on every update, onDown when the stream is lost.
 */
export function openLiveStream({ onReady, onChange, onDown }) {
  const stop = new AbortController();

  const readOnce = async (token) => {
    const connection = new AbortController();
    const abort = () => connection.abort();
    stop.signal.addEventListener('abort', abort, { once: true });
    let watchdog = setTimeout(abort, QUIET_LIMIT);
    try {
      const res = await fetch('/api/live', { headers: { Authorization: `Bearer ${token}` }, signal: connection.signal });
      if (!res.ok) return res.status;
      const reader = res.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';
      for (;;) {
        const { done, value } = await reader.read();
        if (done) return 200;
        clearTimeout(watchdog);
        watchdog = setTimeout(abort, QUIET_LIMIT);
        const parsed = parseEvents(buffer + decoder.decode(value, { stream: true }));
        buffer = parsed.rest;
        for (const e of parsed.events) {
          if (stop.signal.aborted) return 200;
          if (e.name === 'ready') onReady();
          else if (e.name === 'change') onChange(e.data);
        }
      }
    } finally {
      clearTimeout(watchdog);
      stop.signal.removeEventListener('abort', abort);
    }
  };

  (async () => {
    let failures = 0;
    while (!stop.signal.aborted) {
      const token = session.token() || (session.user() ? await refreshSession() : null);
      if (!token || stop.signal.aborted) return;
      const started = Date.now();
      let status = 0;
      try {
        status = await readOnce(token);
      } catch {
        // network error, server restart or watchdog: reconnect below
      }
      if (stop.signal.aborted) return;
      onDown();
      if (status === 401) {
        // Usually the 15-minute access token ran out: renew it. If that fails the session has ended; wait for a new one
        // (this tab signing in again, or changing its password) instead of hammering the server.
        if (session.token() === token) await refreshSession();
        while (!stop.signal.aborted && session.token() === token) await sleep(1000, stop.signal);
        failures = 0;
        continue;
      }
      failures = Date.now() - started > 10_000 ? 0 : failures + 1;
      await sleep(Math.min(MAX_DELAY, 1000 * 2 ** Math.min(failures, 5)) * (0.5 + Math.random() / 2), stop.signal);
    }
  })();

  return () => stop.abort();
}
