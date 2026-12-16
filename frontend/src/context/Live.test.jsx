import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

let stream;
const closed = vi.fn();
const toast = vi.fn();
vi.mock('../services/live.js', () => ({ openLiveStream: (handlers) => { stream = handlers; return closed; } }));
vi.mock('./AuthContext.jsx', () => ({ useAuth: () => ({ user: { id: 7 } }) }));
vi.mock('./Feedback.jsx', () => ({ useFeedback: () => ({ toast }) }));
const { LiveProvider, useLive, useLiveStatus } = await import('./Live.jsx');

const load = vi.fn();
function Page() {
  useLive(['transactions'], load);
  return <p>{useLiveStatus() ? 'live' : 'connecting'}</p>;
}
const wait = (ms) => act(() => vi.advanceTimersByTimeAsync(ms));

beforeEach(() => { vi.useFakeTimers(); load.mockReset(); toast.mockReset(); render(<LiveProvider><Page /></LiveProvider>); });
afterEach(() => { cleanup(); vi.useRealTimers(); });

describe('live updates', () => {
  it('reloads once for a burst, and only for topics the page shows', async () => {
    act(() => stream.onReady());
    act(() => { for (let i = 0; i < 5; i++) stream.onChange({ topic: 'transactions', alert: null }); stream.onChange({ topic: 'tickets', alert: null }); });
    await wait(200);
    expect(load).toHaveBeenCalledTimes(1);
    expect(load).toHaveBeenCalledWith(true);
  });

  it('does not lose an update that arrives while a reload is running', async () => {
    let finish;
    load.mockImplementationOnce(() => new Promise((r) => { finish = r; }));
    act(() => stream.onChange({ topic: 'transactions', alert: null }));
    await wait(200);
    act(() => stream.onChange({ topic: 'transactions', alert: null }));
    await wait(5000);
    expect(load).toHaveBeenCalledTimes(1);
    await act(async () => finish());
    await wait(1000);
    expect(load).toHaveBeenCalledTimes(2);
  });

  it('reloads after a reconnect, because updates may have been missed', async () => {
    act(() => stream.onReady());
    expect(screen.getByText('live')).toBeTruthy();
    act(() => stream.onDown());
    expect(screen.getByText('connecting')).toBeTruthy();
    act(() => stream.onReady());
    await wait(200);
    expect(load).toHaveBeenCalledTimes(1);
  });

  it('falls back to polling only while disconnected', async () => {
    await wait(31_000);
    expect(load).toHaveBeenCalledTimes(1);
    act(() => stream.onReady());
    await wait(2000);
    load.mockClear();
    await wait(90_000);
    expect(load).not.toHaveBeenCalled();
  });

  it('releases the connection of a background tab and catches up when it is shown again', async () => {
    const show = (hidden) => {
      Object.defineProperty(document, 'hidden', { configurable: true, value: hidden });
      act(() => { document.dispatchEvent(new Event('visibilitychange')); });
    };
    act(() => stream.onReady());
    closed.mockReset();
    show(true);
    await wait(31_000);
    expect(closed).toHaveBeenCalledTimes(1);
    show(false);
    act(() => stream.onReady());
    await wait(200);
    expect(load).toHaveBeenCalledTimes(1);
  });

  it('shows a toast for incoming money but not for the customer\'s own actions', () => {
    act(() => stream.onChange({ topic: 'alerts', alert: { type: 'MONEY_RECEIVED', message: 'You received ₹500' } }));
    act(() => stream.onChange({ topic: 'alerts', alert: { type: 'TRANSACTION_HELD', message: 'held' } }));
    expect(toast.mock.calls).toEqual([['You received ₹500', 'success']]);
  });
});
