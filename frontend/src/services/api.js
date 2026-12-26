// Small fetch wrapper: adds the JWT, a per-browser device id, and idempotency keys for money movements.

const TOKEN_KEY = 'securepay.token';
const USER_KEY = 'securepay.user';
const DEVICE_KEY = 'securepay.deviceId';

function read(key) {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function write(key, value) {
  try {
    if (value === null) localStorage.removeItem(key);
    else localStorage.setItem(key, value);
  } catch {
    /* storage unavailable (private mode); the session just won't survive a reload */
  }
}

let memoryDeviceId = null;

/** A random id this browser keeps, so the backend can recognise "the same device" next time. */
export function deviceId() {
  let id = read(DEVICE_KEY) || memoryDeviceId;
  if (!id) {
    id = crypto.randomUUID();
    memoryDeviceId = id;
    write(DEVICE_KEY, id);
  }
  return id;
}

/**
 * The access token lives only in this tab's memory, so a script injected into the page cannot find it in storage, and
 * it lasts 15 minutes. The refresh token is an HttpOnly cookie that page scripts cannot read at all; the browser sends
 * it only to /api/auth/refresh and /api/auth/logout. localStorage keeps just the user's name and role for the menus.
 */
let memoryToken = null;
const listeners = new Set();

export const session = {
  token: () => memoryToken,
  user: () => {
    try {
      return JSON.parse(read(USER_KEY) || 'null');
    } catch {
      return null;
    }
  },
  save(token, user) {
    memoryToken = token;
    if (user) write(USER_KEY, JSON.stringify(user));
  },
  clear() {
    memoryToken = null;
    write(USER_KEY, null);
    write(TOKEN_KEY, null); // tokens stored by older versions of the app
    listeners.forEach((fn) => fn());
  },
  /** Called when the session ends without the user pressing "Sign out" (expired, revoked elsewhere). */
  onEnded(fn) {
    listeners.add(fn);
    return () => { listeners.delete(fn); };
  },
};

/** Marks requests as coming from this app; the server refuses cookie-based calls without it (CSRF protection). */
const CLIENT_HEADER = { 'X-SecurePay-Client': 'web' };
let refreshing = null;

async function doRefresh() {
  const before = memoryToken;
  const run = async () => {
    // Another tab may have refreshed while this one waited for the lock; the cookie it left is the current one.
    const res = await fetch('/api/auth/refresh', { method: 'POST', headers: { ...CLIENT_HEADER, 'X-Device-Id': deviceId() }, credentials: 'same-origin' });
    // Only a refusal ends the session. A 502 while the server restarts, or a 429, says nothing about it.
    if (res.status === 401 || res.status === 403) return null;
    if (!res.ok) throw new Error(`refresh failed (${res.status})`);
    const data = await res.json();
    session.save(data.token, data.user);
    return data.token;
  };
  try {
    // One refresh at a time across all tabs, so two tabs never race with the same one-time refresh cookie.
    const token = navigator.locks?.request ? await navigator.locks.request('securepay-refresh', run) : await run();
    if (!token && memoryToken === before) session.clear();
    return token;
  } catch {
    return null; // offline or restarting: keep the session and let the caller report the network problem
  }
}

/** A fresh access token from the refresh cookie, or null when the session has ended. Concurrent callers share one call. */
export function refreshSession() {
  if (!refreshing) refreshing = doRefresh().finally(() => { refreshing = null; });
  return refreshing;
}

/** Ends this browser's session on the server (and its cookie), then forgets it locally. */
export async function signOut() {
  try {
    await fetch('/api/auth/logout', { method: 'POST', headers: CLIENT_HEADER, credentials: 'same-origin' });
  } catch {
    /* offline: the session still expires on its own */
  }
  memoryToken = null;
  write(USER_KEY, null);
  write(TOKEN_KEY, null);
}

export class ApiError extends Error {
  constructor(status, body) {
    super(body?.message || `Request failed (${status})`);
    this.status = status;
    this.fieldErrors = body?.fieldErrors || {};
  }
}

/** New key per logical operation. Reuse the same key when retrying that operation. */
export const newIdempotencyKey = () => crypto.randomUUID();

/**
 * Keys for requests sent with { idempotent: true }. The server refuses (409) a key reused for different contents, and
 * replays the first answer for the same contents. So: the same request retried after a lost connection or a server
 * error keeps its key (it can never be applied twice), while a changed request, or one sent again after a definite
 * answer (paid, declined, wrong PIN...), gets a new key.
 */
const pendingKeys = new Map();
const MAX_PENDING = 50;

function keyFor(signature) {
  let key = pendingKeys.get(signature);
  if (!key) {
    if (pendingKeys.size >= MAX_PENDING) pendingKeys.delete(pendingKeys.keys().next().value);
    key = newIdempotencyKey();
    pendingKeys.set(signature, key);
  }
  return key;
}

export async function api(path, options = {}) {
  // After a page load the user is remembered but the access token is not: get one from the refresh cookie first.
  if (!session.token() && session.user()) await refreshSession();
  let res = await send(path, options);
  if (res.status === 401 && session.token() !== null && res.sentToken) {
    // The access token ran out (or this session was ended elsewhere). One refresh, then one retry.
    const token = res.sentToken === session.token() ? await refreshSession() : session.token();
    if (token) res = await send(path, options);
  }
  return handle(res, options);
}

async function send(path, { method = 'GET', body, idempotencyKey, idempotent, pin } = {}) {
  const signature = idempotent ? `${method} ${path} ${JSON.stringify(body ?? null)} ${pin ?? ''}` : null;
  if (signature) idempotencyKey = keyFor(signature);
  const headers = { 'X-Device-Id': deviceId() };
  const token = session.token();
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (idempotencyKey) headers['Idempotency-Key'] = idempotencyKey;
  if (pin) headers['X-Payment-Pin'] = pin; // payment PIN, required by the server once the customer has set one

  let res;
  try {
    res = await fetch(`/api${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, { message: 'Cannot reach the SecurePay server. Is the backend running on port 8080?' });
  }
  res.sentToken = token;
  // A definite answer: this exact request is finished, so sending it again later is a new payment with a new key.
  if (signature && res.status < 500 && res.status !== 401) pendingKeys.delete(signature);
  return res;
}

/** Our server always answers in JSON; anything else is a proxy's error page, which nobody should have to read. */
function parse(text) {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return { message: 'SecurePay is not answering right now. Please try again in a moment.' };
  }
}

async function handle(res, { raw = false } = {}) {
  if (res.status === 401 && res.sentToken) {
    session.clear();
    window.location.assign('/login?expired=1');
    throw new ApiError(401, { message: 'Your session has ended. Please sign in again.' });
  }
  if (raw) {
    if (!res.ok) throw new ApiError(res.status, parse(await res.text()));
    return res;
  }
  const data = parse(await res.text());
  // 422 carries a normal transaction result whose status is FAILED; let the page show it.
  if (!res.ok && res.status !== 422) throw new ApiError(res.status, data);
  return data;
}

/** Fetches a file with the signed-in user's token and lets the browser save it. */
export async function download(path, filename) {
  const res = await api(path, { raw: true });
  const url = URL.createObjectURL(await res.blob());
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
export const money = (n) => (n === null || n === undefined ? '-' : inr.format(Number(n)));

/** Whole rupees without paise when the amount is round, e.g. ₹1,250 or ₹1,250.50. */
const inrShort = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 2, minimumFractionDigits: 0 });
export const moneyShort = (n) => (n === null || n === undefined ? '-' : inrShort.format(Number(n)));

export const initials = (name = '?') => name.split(/\s+/).filter(Boolean).map((p) => p[0]).slice(0, 2).join('').toUpperCase();

/** A stable pastel avatar colour per person, so contacts are easy to tell apart. */
const avatarColors = ['bg-indigo-100 text-indigo-700', 'bg-emerald-100 text-emerald-700', 'bg-amber-100 text-amber-800',
  'bg-rose-100 text-rose-700', 'bg-sky-100 text-sky-700', 'bg-violet-100 text-violet-700', 'bg-teal-100 text-teal-700'];
export const avatarColor = (key = '') => avatarColors[[...String(key)].reduce((s, c) => s + c.charCodeAt(0), 0) % avatarColors.length];

export const timeAgo = (iso) => {
  if (!iso) return '';
  const s = Math.round((Date.now() - new Date(iso).getTime()) / 1000);
  if (s < 60) return 'just now';
  if (s < 3600) return `${Math.floor(s / 60)} min ago`;
  if (s < 86400) return `${Math.floor(s / 3600)} h ago`;
  if (s < 7 * 86400) return `${Math.floor(s / 86400)} d ago`;
  return new Date(iso).toLocaleDateString('en-IN', { day: 'numeric', month: 'short' });
};

export const dateTime = (iso) =>
  iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '-';

export const CATEGORIES = [
  'TRANSFER', 'FOOD', 'SHOPPING', 'EDUCATION', 'TRANSPORT', 'ENTERTAINMENT', 'HEALTHCARE', 'UTILITIES', 'RENT', 'OTHER',
];
