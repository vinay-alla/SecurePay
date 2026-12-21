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

  it('stops when the session has ended, instead of hammering the server', async () => {
    const fetch = vi.fn(async () => new Response('', { status: 401 }));
    vi.stubGlobal('fetch', fetch);
    close = openLiveStream({ onReady: vi.fn(), onChange: vi.fn(), onDown: vi.fn() });
    await vi.advanceTimersByTimeAsync(120_000);
    expect(fetch).toHaveBeenCalledTimes(2); // the stream, then one refresh attempt
    expect(session.token()).toBeNull();
  });
});
