# Project status

What works, what does not, and what is left. Last updated 30 December 2026.
Security details are in [SECURITY.md](SECURITY.md); steps only the owner can do are in [OWNER_TODO.md](OWNER_TODO.md).

## 1. Tech stack and running it locally

| Layer | Technology |
|---|---|
| Frontend | React 18, Vite 6, Tailwind CSS 4, React Router, Recharts; installable PWA; English, Telugu, Hindi |
| Backend | Spring Boot 3.5 (Java 21): Spring Security, Spring Data JPA (Hibernate 6), Bean Validation, Flyway, springdoc OpenAPI, Micrometer |
| Database | PostgreSQL 18 in Docker and on Render; an H2 file database for one-command local development. Migrations `V1`–`V16` |
| Auth | BCrypt passwords. 15-minute JWT access token kept in memory. Rotating refresh token in an HttpOnly cookie. Passkeys (WebAuthn). TOTP 2FA. Payment PIN |
| Payments | Internal double-entry ledger in paise. Razorpay **test mode** for card top-ups |
| Fraud | 15 rule and behaviour signals plus a LightGBM model (FastAPI service, SHAP reasons) |
| Live updates | Server-Sent Events, sent after the database commit. Each open tab holds one connection, so over plain HTTP/1.1 (local use) a browser runs out at six tabs; hosts that serve HTTP/2 do not have this limit |
| Several servers | Optional Redis (`REDIS_URL`) for rate limits and live updates; ShedLock in the database for timed jobs |
| Hosting | Render free plan via `render.yaml`: one app service (Spring Boot serving the React build), one ML service, PostgreSQL |
| CI | GitHub Actions: backend, frontend and ML tests, ESLint, Docker + PostgreSQL smoke test, CodeQL, Dependabot |

**Run locally on Windows** (Java 21, Node 22+, optional Python 3.11+): double-click `start-securepay.cmd` and open
http://localhost:5173. Demo logins are in `.env.example`. Delete `backend/data/` to reset.

**Run with Docker (PostgreSQL, Prometheus, Grafana):**

```powershell
.\scripts\new-env.ps1        # writes .env with fresh random secrets (bash: scripts/new-env.sh)
docker compose up --build
```

Give Docker at least 4 GB of memory. With 2 GB (check `memory=` in `%USERPROFILE%\.wslconfig`) the full stack stalls; there,
build one image at a time and leave out `prometheus` and `grafana`.

**Card top-ups locally:** put Razorpay test keys (`rzp_test_...`) in `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET` and
`RAZORPAY_WEBHOOK_SECRET`. Without them the "Add by card" button is hidden and everything else works.

## 2. Features

✅ fully working · ⚠️ partial, simulated or mocked · ❌ missing

### Money and payments
| Feature | Status | Notes |
|---|---|---|
| Accounts, double-entry ledger, reconciliation | ✅ | Amounts in paise (`BIGINT`). On PostgreSQL the database blocks negative balances and ledger edits |
| Transfers by Pay ID, phone, account number, QR | ✅ | PIN required on every payment. Idempotency keys. Row locks in a fixed order |
| Concurrency safety | ✅ | Tested on H2 and PostgreSQL 18: parallel payments never overdraw or pay twice |
| Add money by card (Razorpay) | ✅ test mode | Signature-checked checkout and webhooks, confirmed with Razorpay's API, credited exactly once. Needs test keys |
| Virtual deposits and withdrawals | ⚠️ | Free virtual money, for the demo. Turn off with `VIRTUAL_DEPOSITS=false` |
| Money requests, contacts, beneficiaries | ✅ | |
| Bills, recharges, merchant payments | ⚠️ | Real ledger movements, but to 13 seeded merchant accounts, one of them foreign |
| Virtual cards | ⚠️ | Simulated cards: freeze, limits, online and international switches, all enforced on the server |
| Scheduled payments | ✅ | Run through the normal pipeline. Monthly payments keep their day; shorter months use the last day |
| Budgets and savings goals | ⚠️ | Budgets track real spending; goals do not move money |
| Statements | ✅ | PDF and CSV from the ledger: opening balance, running balance, totals, closing balance |
| Transaction history | ✅ | Search plus filters for direction, type, status, dates and amount, done on the server |
| Reversals by an analyst | ✅ | Only while the recipient still has the money |

### Security
| Feature | Status | Notes |
|---|---|---|
| Password hashing, policy, lockout | ✅ | BCrypt 12. 5 tries, then 15 minutes. Race-safe |
| Access and refresh tokens | ✅ | 15-minute JWT in memory. Rotating HttpOnly cookie with reuse detection |
| Passkeys | ✅ | Next to password and 2FA. The device checks the person, so no code is asked. Adding one needs the password |
| 2FA | ✅ | Authenticator app (TOTP) with recovery codes, or emailed codes |
| Active sessions, login history, devices | ✅ | Security page |
| Rate limits | ✅ | Per IP and per customer for payments. Shared between servers when `REDIS_URL` is set |
| Secure headers, CSP, CORS, CSRF | ✅ | See SECURITY.md |
| Audit log with IP | ✅ | Append-only on PostgreSQL |
| Field encryption | ✅ | Phone numbers and TOTP secrets (AES-256-GCM) |
| Email delivery | ⚠️ | Codes and security alerts are emailed once Resend or SMTP keys are set (not set on the live site yet); otherwise codes appear on screen in demo mode. No SMS |

### Fraud and operations
| Feature | Status | Notes |
|---|---|---|
| Rule engine (unusual amount, velocity, new device, takeover pattern, reported payees and more) | ✅ | 15 signals, tunable by admins |
| ML model | ⚠️ | Works with SHAP reasons, but trained on synthetic data unless you add the PaySim CSV (steps in OWNER_TODO.md) |
| Review queue, approve or reject held payments | ✅ | |
| Fraud cases, money-flow network graph, simulation lab, ML monitoring | ✅ | |
| Learning from analysts | ⚠️ | Decisions on reviewed payments download as training data without personal data, and `train.py --feedback` learns from them. Retraining is started by hand. Only payments made since `V16` count |
| Admin search and audit log | ✅ | Transactions: text, status and risk combined. Audit log shows IPs |
| Notifications for every transaction | ✅ | Notification list plus live pop-ups |
| Support tickets and assistant | ⚠️ | Tickets are real. The assistant follows rules; it is not an AI |

### Missing (❌)
- Real bank rails, KYC, payouts, refunds of card top-ups back to the card
- SMS delivery

## 3. Hardcoded data, mocks, TODOs and dead code

- **Seeded data:** demo users (Demo Customer, Ravi, Meera, Lucky Prize Desk, admin, Priya Analyst), 13 merchants, a
  scam scenario and history. The public demo wipes and re-seeds them daily.
- **Shared demo logins** are published on purpose for the demo. Outside demo mode the app refuses the default admin password.
- **Illustrative UI text:** the landing page's terminal feed, "< 1 s" and "24 × 7" claims, and the static
  "Fraud Shield on" badges.
- **README badges** for tests and coverage come from CI. They appear after the first run on `main`.
- **TODO/FIXME comments:** none.
- **Dead code:** none known.

## 4. Bugs and security issues found, and what happened to them

Found in the audit and **fixed**:

| Problem | Fix |
|---|---|
| With the default JWT secret, anyone could forge an admin token | The app refuses to start with a published secret outside `dev` |
| Forgot-password showed the reset code to anyone in demo mode | Only shown to a device the account already trusts |
| Recipients saw the sender's risk score, failure reason and failed or pending payments | Recipients see completed and reversed payments only, without risk details |
| Transfers worked without a PIN when none was set | PIN required for every payment (HTTP 428 when none is set) |
| An idempotency key reused with a different amount returned the old result | HTTP 409 |
| Parallel wrong PINs or passwords got past the lockouts | Counted under a row lock |
| Login answered faster for unknown emails | A dummy BCrypt check |
| Resending an OTP gave fresh guesses | At most 3 resends; attempts carry over |
| No limit on wrong "current password" attempts | Same lockout as sign-in |
| Bad paging or filter values gave HTTP 500 | Validation, HTTP 400 |
| Money in `NUMERIC` with `BigDecimal`; the database allowed negative balances and ledger edits | Paise as `BIGINT`, `CHECK` constraints, append-only triggers |
| Audit log had no IP address | Added |
| Phone numbers in plain text | Encrypted, looked up by HMAC |
| 60-minute token in `localStorage` (readable by any script on the page) | 15-minute token in memory and a rotating HttpOnly cookie |
| No security headers | CSP and the rest, from both Spring and nginx |
| Docker Compose exposed its ports to the whole network, the web app last of all. On Windows that also sent the web app through WSL's relay, which lost parallel connections, so pages hung | All bound to 127.0.0.1, checked by `scripts/compose.test.mjs` |
| Card top-up credited 4 times when the checkout callback and webhook raced (found by a new test) | Lock, then re-read the row |
| Statement downloads failed with a 500 on PostgreSQL, the live site included: the audit entry was written in a read-only transaction, which H2 allows | Fixed, tested on PostgreSQL; `AuditService` now refuses it on every database, and the smoke test downloads a statement |
| CSV statements broke columns with grouped numbers ("1,250.50") | Plain numbers |
| Signing in to a locked account answered HTTP 423, which confirmed the email exists | The same 401, text and response time as an unknown email |
| The card "international" switch did nothing | Merchants have a country; a foreign payment is declined while the switch is off |
| A monthly payment on the 31st drifted to the 28th for good | The original day is stored |
| Alerts claimed to have been sent by email and SMS | Warnings are really emailed when mail is configured, and marked only after delivery; SMS removed |
| Sending one email could wait about 5 seconds for a lookup of the server's own name (found by a new test) | The sender's domain is used instead |
| Two servers starting on an empty database crashed on duplicate demo data (found by a new test) | They take turns |
| The admin customer list ran one query per customer | One query for all accounts |
| `DATABASE_URL` from some hosts failed (`channel_binding`, `+` in passwords, `Asia/Calcutta`) | Translated in `DatabaseUrlConfig` |
| Waking the sleeping free-plan site took over four minutes, long enough for Render to answer 502 | The hosting image starts from a class archive with the quick compiler: 33 → 6 seconds of CPU time per start (measured on a PC, H2) |

**Still open** (low risk, documented in SECURITY.md): registration shows whether an email is taken; demo mode shows
one-time codes; email stored in plain text; OpenAPI docs public on the demo; the balance list does not ask for the PIN.

**Fresh clone:** builds and passes all suites with Java 21 and Node 22. Things that trip people up: ports 8080, 5173,
3000, 9090 and 8000 must be free.

## 5. Roadmap

1. **Operations:** the steps in [OWNER_TODO.md](OWNER_TODO.md), first of all moving off the free database before about
   17 January 2027. Send logs and alerts to an external service.
2. **Fraud:** train on PaySim; retrain on analyst decisions on a schedule instead of by hand.
3. **Performance:** split the hot system cash account.

### Future scope

- **SMS** codes and alerts: not started. Needs a paid provider and, in India, sender registration.
- **Redis** and **passkeys** were meant to wait too, but were already built and tested when that was decided. Redis stays
  off unless `REDIS_URL` is set. A next step would be Redis on the live site, which only matters with a second server.
