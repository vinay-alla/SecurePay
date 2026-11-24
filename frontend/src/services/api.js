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

export const session = {
  token: () => read(TOKEN_KEY),
  user: () => {
    try {
      return JSON.parse(read(USER_KEY) || 'null');
    } catch {
      return null;
    }
  },
  save(token, user) {
    write(TOKEN_KEY, token);
    write(USER_KEY, JSON.stringify(user));
  },
  clear() {
    write(TOKEN_KEY, null);
    write(USER_KEY, null);
  },
};

export class ApiError extends Error {
  constructor(status, body) {
    super(body?.message || `Request failed (${status})`);
    this.status = status;
    this.fieldErrors = body?.fieldErrors || {};
  }
}

/** New key per logical operation. Reuse the same key when retrying that operation. */
export const newIdempotencyKey = () => crypto.randomUUID();

export async function api(path, { method = 'GET', body, idempotencyKey, raw = false } = {}) {
  const headers = { 'X-Device-Id': deviceId() };
  const token = session.token();
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (idempotencyKey) headers['Idempotency-Key'] = idempotencyKey;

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

  if (res.status === 401 && token) {
    session.clear();
    window.location.assign('/login?expired=1');
    throw new ApiError(401, { message: 'Session expired' });
  }
  if (raw) {
    if (!res.ok) throw new ApiError(res.status, { message: await res.text() });
    return res;
  }
  const text = await res.text();
  let data = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = { message: text };
    }
  }
  // 422 carries a normal transaction result whose status is FAILED; let the page show it.
  if (!res.ok && res.status !== 422) throw new ApiError(res.status, data);
  return data;
}

const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
export const money = (n) => (n === null || n === undefined ? '-' : inr.format(Number(n)));

export const dateTime = (iso) =>
  iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '-';

export const CATEGORIES = [
  'TRANSFER', 'FOOD', 'SHOPPING', 'EDUCATION', 'TRANSPORT', 'ENTERTAINMENT', 'HEALTHCARE', 'UTILITIES', 'RENT', 'OTHER',
];
