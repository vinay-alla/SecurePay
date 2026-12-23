#!/usr/bin/env node
// End-to-end smoke test for a running SecurePay: local, Docker, CI or the live Render URL.
//
//   node scripts/smoke-test.mjs http://localhost:8080
//   REQUIRE_ML=1 node scripts/smoke-test.mjs https://securepay-xxxx.onrender.com
//
// Uses the seeded demo logins (override with SMOKE_ADMIN_EMAIL / _PASSWORD and SMOKE_DEMO_EMAIL / _PASSWORD).
// Read-only apart from one simulation run, which creates a few demo accounts and a fraud case (the public demo
// wipes these at its daily reset). Needs Node 18+ (global fetch); no other dependencies.

const base = (process.argv[2] || process.env.SMOKE_URL || 'http://localhost:8080').replace(/\/$/, '');
const requireMl = process.env.REQUIRE_ML === '1';
const waitSeconds = Number(process.env.SMOKE_WAIT_SECONDS || 0);
const admin = {
  email: process.env.SMOKE_ADMIN_EMAIL || 'admin@securepay.local',
  password: process.env.SMOKE_ADMIN_PASSWORD || 'Admin@12345',
};
const demo = {
  email: process.env.SMOKE_DEMO_EMAIL || 'demo@securepay.local',
  password: process.env.SMOKE_DEMO_PASSWORD || 'Demo@12345',
};

let failures = 0;
const ok = (msg) => console.log(`  ok    ${msg}`);
const fail = (msg) => { failures++; console.log(`  FAIL  ${msg}`); };
const check = (cond, msg, detail = '') => (cond ? ok(msg) : fail(detail ? `${msg} (${detail})` : msg));

async function call(path, { method = 'GET', token, body } = {}) {
  const res = await fetch(base + path, {
    method,
    headers: {
      ...(body ? { 'Content-Type': 'application/json' } : {}),
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      'X-Device-Id': 'smoke-test',
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch { /* not JSON */ }
  return { status: res.status, text, json, headers: res.headers };
}

async function waitUntilReady() {
  const deadline = Date.now() + waitSeconds * 1000;
  for (;;) {
    try {
      const r = await call('/actuator/health/readiness');
      if (r.json?.status === 'UP') return r;
      if (Date.now() >= deadline) return r;
    } catch (e) {
      if (Date.now() >= deadline) return { status: 0, text: String(e.cause?.code || e.message) };
    }
    await new Promise((r) => setTimeout(r, 3000));
  }
}

async function login({ email, password }) {
  const r = await call('/api/auth/login', { method: 'POST', body: { email, password } });
  if (r.status !== 200) return { error: `HTTP ${r.status} ${r.text.slice(0, 120)}` };
  if (r.json?.twoFactorRequired) return { error: 'two-step sign-in is turned on for this account' };
  const cookie = r.headers.get('set-cookie') || '';
  return { token: r.json?.token, cookieSafe: /sp_refresh=/.test(cookie) && /HttpOnly/i.test(cookie) && /SameSite=Strict/i.test(cookie), leaked: 'refreshToken' in (r.json || {}) };
}

console.log(`SecurePay smoke test against ${base}${requireMl ? ' (ML required)' : ''}`);

// The docker-compose nginx only forwards /api, so there readiness is checked on the backend's own port instead.
if (process.env.SMOKE_VIA_NGINX !== '1') {
  const ready = await waitUntilReady();
  check(ready.json?.status === 'UP', 'backend is ready (/actuator/health/readiness)', `HTTP ${ready.status} ${ready.text.slice(0, 80)}`);
  if (failures) process.exit(1);
}

const page = await call('/');
check(page.status === 200 && page.text.includes('id="root"'), 'web app is served at /', `HTTP ${page.status}`);
const csp = page.headers.get('content-security-policy') || '';
check(csp.includes("script-src 'self'") && csp.includes("object-src 'none'"), 'pages send a Content-Security-Policy', csp ? csp.slice(0, 80) : 'missing');
const deepLink = await call('/app/pay');
check(deepLink.status === 200 && deepLink.text.includes('id="root"'), 'deep links fall back to the web app (/app/pay)', `HTTP ${deepLink.status}`);

const config = await call('/api/public/config');
check(config.status === 200 && typeof config.json?.publicDemo === 'boolean', 'public config endpoint answers',
  `HTTP ${config.status}`);
if (config.json) console.log(`        publicDemo=${config.json.publicDemo} emailDelivery=${config.json.emailDelivery} nextResetAt=${config.json.nextResetAt}`);

const anon = await call('/api/accounts');
check(anon.status === 401 || anon.status === 403, 'API rejects calls without a token', `HTTP ${anon.status}`);

const a = await login(admin);
check(a.token, `analyst can sign in (${admin.email})`, a.error);
if (a.token) {
  const health = await call('/api/admin/health', { token: a.token });
  check(health.status === 200 && health.json?.database === 'UP', 'database is up', `HTTP ${health.status} ${health.text.slice(0, 120)}`);
  if (health.json) console.log(`        database=${health.json.database} mlService=${health.json.mlService} customers=${health.json.customers}`);
  if (requireMl) check(health.json?.mlService === 'UP', 'ML service is reachable from the backend', `mlService=${health.json?.mlService}`);

  const sim = await call('/api/admin/simulations/ACCOUNT_TAKEOVER', { method: 'POST', token: a.token });
  const last = sim.json?.steps?.at(-1);
  check(sim.status === 200 && last?.status === 'DECLINED', 'account-takeover simulation is declined by Fraud Shield',
    `HTTP ${sim.status} last step: ${last ? `${last.status} score ${last.score}` : sim.text.slice(0, 120)}`);
  if (last) console.log(`        final step: ${last.status}, score ${last.score}, ${last.level}`);
}

/** Opens the live-update stream and waits for its first event, which also proves no proxy on the way buffers it. */
async function liveStreamOpens(token) {
  const stop = new AbortController();
  const timer = setTimeout(() => stop.abort(), 10_000);
  try {
    const res = await fetch(`${base}/api/live`, { headers: { Authorization: `Bearer ${token}` }, signal: stop.signal });
    const { value } = await res.body.getReader().read();
    const text = new TextDecoder().decode(value);
    return text.includes('event:ready') ? null : `HTTP ${res.status} ${text.slice(0, 80)}`;
  } catch (e) {
    return e.name === 'AbortError' ? 'no event within 10 s' : e.message;
  } finally {
    clearTimeout(timer);
    stop.abort();
  }
}

const d = await login(demo);
check(d.token, `customer can sign in (${demo.email})`, d.error);
if (d.token) check(d.cookieSafe && !d.leaked, 'refresh token is an HttpOnly, SameSite=Strict cookie and not in the body', 'cookie missing or unsafe');
if (d.token) {
  const accounts = await call('/api/accounts', { token: d.token });
  check(accounts.status === 200 && Array.isArray(accounts.json) && accounts.json.length > 0, 'customer sees their accounts',
    `HTTP ${accounts.status}`);
  const today = new Date().toISOString().slice(0, 10);
  const statement = await call(`/api/accounts/${accounts.json?.[0]?.id}/statement?from=${today}&to=${today}&format=pdf`, { token: d.token });
  check(statement.status === 200 && statement.text.startsWith('%PDF'), 'account statement downloads as a PDF', `HTTP ${statement.status}`);
  const problem = await liveStreamOpens(d.token);
  check(!problem, 'live updates stream opens (/api/live)', problem);
}

console.log(failures ? `\n${failures} check(s) failed` : '\nAll checks passed');
process.exit(failures ? 1 : 0);
