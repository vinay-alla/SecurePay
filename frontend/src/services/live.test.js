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

  it('after a 401 waits for a new token instead of hammering the server', async () => {
    const fetch = vi.fn(async () => new Response('', { status: 401 }));
    vi.stubGlobal('fetch', fetch);
    close = openLiveStream({ onReady: vi.fn(), onChange: vi.fn(), onDown: vi.fn() });
    await vi.advanceTimersByTimeAsync(120_000);
    expect(fetch).toHaveBeenCalledTimes(1);
    session.save('token-2', { id: 1 });
    await vi.advanceTimersByTimeAsync(1000);
    expect(fetch.mock.calls[1][1].headers.Authorization).toBe('Bearer token-2');
  });
});
