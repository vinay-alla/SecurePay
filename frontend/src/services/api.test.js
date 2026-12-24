import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, signOut, initials, money, moneyShort, newIdempotencyKey, session, timeAgo } from './api.js';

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

  it('a server that is restarting does not sign the customer out', async () => {
    session.save(null, { id: 1 });
    const page = '<html><h1>502 Bad Gateway</h1></html>';
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response(page, { status: 502 }));
    const err = await api('/accounts').catch((e) => e);
    expect(err.status).toBe(502);
    expect(err.message).toBe('SecurePay is not answering right now. Please try again in a moment.'); // never raw HTML
    expect(session.user()).toEqual({ id: 1 });
  });

  it('a refused refresh cookie does end the session', async () => {
    session.save(null, { id: 1 });
    reply(401, { message: 'Please sign in again' });
    await api('/accounts').catch(() => {});
    expect(session.user()).toBeNull();
  });

  it('a failed download shows the message, not the raw answer', async () => {
    reply(400, { message: 'Choose a shorter period' });
    const err = await api('/accounts/1/statement', { raw: true }).catch((e) => e);
    expect(err.message).toBe('Choose a shorter period');
  });

  it('explains when the server cannot be reached', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    const err = await api('/accounts').catch((e) => e);
    expect(err.status).toBe(0);
    expect(err.message).toMatch(/Cannot reach the SecurePay server/);
  });

  it('after a reload gets an access token from the refresh cookie before the first call', async () => {
    localStorage.setItem('securepay.user', JSON.stringify({ id: 1 }));
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (url) => (url === '/api/auth/refresh'
      ? new Response(JSON.stringify({ token: 'fresh', user: { id: 1 } }), { status: 200 })
      : new Response('[]', { status: 200 })));
    await api('/accounts');
    expect(fetchMock.mock.calls[0][0]).toBe('/api/auth/refresh');
    expect(fetchMock.mock.calls[1][1].headers.Authorization).toBe('Bearer fresh');
    expect(localStorage.getItem('securepay.token')).toBeNull(); // never written to storage
  });

  it('renews an expired access token once and repeats the request', async () => {
    session.save('old', { id: 1 });
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (url, init) => {
      if (url === '/api/auth/refresh') return new Response(JSON.stringify({ token: 'new', user: { id: 1 } }), { status: 200 });
      return new Response('{"ok":true}', { status: init.headers.Authorization === 'Bearer new' ? 200 : 401 });
    });
    expect(await api('/accounts')).toEqual({ ok: true });
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });

  it('signing out tells the server, so the refresh cookie stops working', async () => {
    session.save('t', { id: 1 });
    const fetchMock = reply(200, { message: 'Signed out' });
    await signOut();
    expect(fetchMock.mock.calls[0][0]).toBe('/api/auth/logout');
    expect(session.token()).toBeNull();
    expect(session.user()).toBeNull();
  });

  it('keeps the idempotency key for a retry after a lost connection, and uses a new one for any other request', async () => {
    session.save('t', { id: 1 });
    const keys = [];
    let fail = true;
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (url, init) => {
      keys.push(init.headers['Idempotency-Key']);
      if (fail) { fail = false; throw new TypeError('Failed to fetch'); }
      return new Response('{"transaction":{"status":"COMPLETED"}}', { status: 200 });
    });
    const pay = (amount) => api('/pay', { method: 'POST', body: { amount }, idempotent: true }).catch(() => null);
    await pay(100); // connection lost
    await pay(100); // same payment retried: same key, so it can never be charged twice
    await pay(100); // finished; paying the same amount again is a new payment
    await pay(250); // different contents: different key
    expect(keys[1]).toBe(keys[0]);
    expect(keys[2]).not.toBe(keys[1]);
    expect(new Set(keys.slice(1)).size).toBe(3);
  });
});
