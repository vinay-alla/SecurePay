import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from './api.js';
import { openLiveStream, parseEvents } from './live.js';

describe('parseEvents', () => {
  it('reads complete events and keeps the unfinished tail', () => {
    const { events, rest } = parseEvents('event:ready\ndata:{}\n\n:keep-alive\n\nevent:change\ndata:{"topic":"accounts"}\n\nevent:cha');
    expect(events).toEqual([{ name: 'ready', data: {} }, { name: 'change', data: { topic: 'accounts' } }]);
    expect(rest).toBe('event:cha');
  });
});

describe('openLiveStream', () => {
  let close;
  beforeEach(() => { vi.useFakeTimers(); session.save('token-1', { id: 1 }); });
  afterEach(() => { close?.(); vi.useRealTimers(); vi.unstubAllGlobals(); session.clear(); });

  const stream = (...chunks) => new Response(new ReadableStream({
    start(c) { chunks.forEach((x) => c.enqueue(new TextEncoder().encode(x))); c.close(); },
  }));

  it('delivers events split across chunks, sends the token in a header, and reconnects when the stream ends', async () => {
    const fetch = vi.fn(async () => stream('event:ready\ndata:{}\n\nevent:change\nda', 'ta:{"topic":"accounts","alert":null}\n\n'));
    vi.stubGlobal('fetch', fetch);
    const onReady = vi.fn(); const onChange = vi.fn(); const onDown = vi.fn();
    close = openLiveStream({ onReady, onChange, onDown });
    await vi.advanceTimersByTimeAsync(0);
    expect(onChange).toHaveBeenCalledWith({ topic: 'accounts', alert: null });
    expect(onDown).toHaveBeenCalledTimes(1);
    expect(fetch).toHaveBeenCalledWith('/api/live', expect.objectContaining({ headers: { Authorization: 'Bearer token-1' } }));
    await vi.advanceTimersByTimeAsync(2000);
    expect(onReady).toHaveBeenCalledTimes(2);
  });

  it('after a 401 renews the access token from the refresh cookie and reconnects with the new one', async () => {
    const fetch = vi.fn(async (url) => (url === '/api/auth/refresh'
      ? new Response(JSON.stringify({ token: 'token-2', user: { id: 1 } }), { status: 200 })
      : new Response('', { status: fetch.mock.calls.length === 1 ? 401 : 200 })));
    vi.stubGlobal('fetch', fetch);
    close = openLiveStream({ onReady: vi.fn(), onChange: vi.fn(), onDown: vi.fn() });
    await vi.advanceTimersByTimeAsync(100);
    expect(fetch.mock.calls[1][0]).toBe('/api/auth/refresh');
    expect(fetch.mock.calls[1][1].headers['X-SecurePay-Client']).toBe('web');
    expect(fetch.mock.calls[2][1].headers.Authorization).toBe('Bearer token-2');
  });

  it('closes the stream when the page is left and reopens it when the page comes back', async () => {
    // Browsers keep a left page in memory for the Back button, with its requests open. They allow six connections
    // per site over HTTP/1.1, so six such pages used to block every other request.
    const signals = [];
    vi.stubGlobal('fetch', vi.fn(async (url, { signal }) => {
      signals.push(signal);
      return new Response(new ReadableStream({ start(c) { signal.addEventListener('abort', () => c.error(new Error('aborted'))); } }));
    }));
    close = openLiveStream({ onReady: vi.fn(), onChange: vi.fn(), onDown: vi.fn() });
    await vi.advanceTimersByTimeAsync(0);
    expect(signals).toHaveLength(1);

    window.dispatchEvent(new Event('pagehide'));
    expect(signals[0].aborted).toBe(true);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(signals).toHaveLength(1); // nothing is opened from a page nobody is looking at

    window.dispatchEvent(new Event('pageshow'));
    await vi.advanceTimersByTimeAsync(0);
    expect(signals).toHaveLength(2);
    expect(signals[1].aborted).toBe(false);
  });

  it('keeps trying when the server is down at page load', async () => {
    session.save(null, { id: 1 }); // a reloaded page: the user is remembered, the token is not
    let up = false;
    vi.stubGlobal('fetch', vi.fn(async (url) => {
      if (!up) return new Response('Bad Gateway', { status: 502 });
      return url === '/api/auth/refresh' ? new Response(JSON.stringify({ token: 'token-2', user: { id: 1 } })) : stream('event:ready\ndata:{}\n\n');
    }));
    const onReady = vi.fn();
    close = openLiveStream({ onReady, onChange: vi.fn(), onDown: vi.fn() });
    await vi.advanceTimersByTimeAsync(5000);
    expect(onReady).not.toHaveBeenCalled();
    up = true;
    await vi.advanceTimersByTimeAsync(16_000);
    expect(onReady).toHaveBeenCalled();
  });

  it('stops when the session has ended, instead of hammering the server', async () => {
    const fetch = vi.fn(async () => new Response('', { status: 401 }));
    vi.stubGlobal('fetch', fetch);
    close = openLiveStream({ onReady: vi.fn(), onChange: vi.fn(), onDown: vi.fn() });
    await vi.advanceTimersByTimeAsync(120_000);
    expect(fetch).toHaveBeenCalledTimes(2); // the stream, then one refresh attempt
    expect(session.token()).toBeNull();
  });
});
