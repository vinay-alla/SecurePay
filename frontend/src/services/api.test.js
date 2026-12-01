import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, initials, money, moneyShort, newIdempotencyKey, session, timeAgo } from './api.js';

describe('formatting helpers', () => {
  it('formats rupees the Indian way', () => {
    expect(money(150000)).toBe('₹1,50,000.00');
    expect(moneyShort(1250)).toBe('₹1,250');
    expect(moneyShort(1250.5)).toBe('₹1,250.5');
    expect(money(null)).toBe('-');
  });

  it('builds initials from names', () => {
    expect(initials('Asha Verma')).toBe('AV');
    expect(initials('  ravi  ')).toBe('R');
    expect(initials('Lucky Prize Desk')).toBe('LP');
  });

  it('describes recent times in words', () => {
    const now = Date.now();
    expect(timeAgo(new Date(now - 10_000).toISOString())).toBe('just now');
    expect(timeAgo(new Date(now - 5 * 60_000).toISOString())).toBe('5 min ago');
    expect(timeAgo(new Date(now - 3 * 3_600_000).toISOString())).toBe('3 h ago');
  });

  it('makes a fresh idempotency key every time', () => {
    expect(newIdempotencyKey()).not.toBe(newIdempotencyKey());
  });
});

describe('api client', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    session.clear();
  });

  const reply = (status, body) => vi.spyOn(globalThis, 'fetch').mockResolvedValue(
    new Response(body === undefined ? '' : JSON.stringify(body), { status }),
  );

  it('sends the token, device id, idempotency key and payment PIN headers', async () => {
    session.save('jwt-123', { id: 1 });
    const fetchMock = reply(200, { ok: true });
    await api('/pay', { method: 'POST', body: { amount: 5 }, idempotencyKey: 'k-1', pin: '7391' });
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/pay');
    expect(init.headers.Authorization).toBe('Bearer jwt-123');
    expect(init.headers['Idempotency-Key']).toBe('k-1');
    expect(init.headers['X-Payment-Pin']).toBe('7391');
    expect(init.headers['X-Device-Id']).toBeTruthy();
    expect(JSON.parse(init.body)).toEqual({ amount: 5 });
  });

  it('turns error responses into ApiError with field errors', async () => {
    reply(400, { message: 'Please correct the highlighted fields', fieldErrors: { amount: 'too small' } });
    const err = await api('/pay', { method: 'POST', body: {} }).catch((e) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect(err.status).toBe(400);
    expect(err.fieldErrors.amount).toBe('too small');
  });

  it('returns 422 bodies, because a FAILED payment is a normal result to show', async () => {
    reply(422, { transaction: { status: 'FAILED' }, message: 'Insufficient funds' });
    const res = await api('/pay', { method: 'POST', body: {} });
    expect(res.transaction.status).toBe('FAILED');
  });

  it('explains when the server cannot be reached', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    const err = await api('/accounts').catch((e) => e);
    expect(err.status).toBe(0);
    expect(err.message).toMatch(/Cannot reach the SecurePay server/);
  });
});
