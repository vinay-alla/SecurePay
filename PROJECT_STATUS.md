# Project status

Audit of the whole codebase, and what the `production-grade` work changed. Last updated 21 December 2026.
Security details are in [SECURITY.md](SECURITY.md).

## 1. Tech stack and running it locally

| Layer | Technology |
|---|---|
| Frontend | React 18, Vite 6, Tailwind CSS 4, React Router, Recharts; installable PWA; English, Telugu, Hindi |
| Backend | Spring Boot 3.5 (Java 21): Spring Security, Spring Data JPA (Hibernate 6), Bean Validation, Flyway, springdoc OpenAPI, Micrometer |
| Database | PostgreSQL 18 in Docker and on Render; an H2 file database for one-command local development. Migrations `V1`–`V10` |
| Auth | BCrypt passwords. 15-minute JWT access token kept in memory. Rotating refresh token in an HttpOnly cookie. TOTP 2FA. Payment PIN |
| Payments | Internal double-entry ledger in paise. Razorpay **test mode** for card top-ups |
| Fraud | 15 rule and behaviour signals plus a LightGBM model (FastAPI service, SHAP reasons) |
| Live updates | Server-Sent Events, sent after the database commit |
| Hosting | Render free plan via `render.yaml`: one app service (Spring Boot serving the React build), one ML service, PostgreSQL |
| CI | GitHub Actions: backend, frontend and ML tests, ESLint, Docker + PostgreSQL smoke test, CodeQL, Dependabot |

**Run locally on Windows** (Java 21, Node 22+, optional Python 3.11+): double-click `start-securepay.cmd` and open
http://localhost:5173. Demo logins are in `.env.example`. Delete `backend/data/` to reset.

**Run with Docker (PostgreSQL, Prometheus, Grafana):**

```powershell
.\scripts\new-env.ps1        # writes .env with fresh random secrets (bash: scripts/new-env.sh)
docker compose up --build
```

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
| Money requests, contacts, beneficiaries | ✅ | `/app/beneficiaries` has no menu link (reachable from People) |
| Bills, recharges, merchant payments | ⚠️ | Real ledger movements, but to 12 seeded merchant accounts |
| Virtual cards | ⚠️ | Simulated cards: freeze, limits, online/international toggles. The international toggle is shown but not enforced |
| Scheduled payments | ✅ | Run through the normal pipeline. Known quirk: a monthly payment on the 31st drifts to the 30th or 28th after a shorter month |
| Budgets and savings goals | ⚠️ | Budgets track real spending; goals do not move money |
| Statements | ✅ | PDF and CSV from the ledger: opening balance, running balance, totals, closing balance |
| Transaction history | ✅ | Search plus filters for direction, type, status, dates and amount, done on the server |
| Reversals by an analyst | ✅ | Only while the recipient still has the money |

### Security
| Feature | Status | Notes |
|---|---|---|
| Password hashing, policy, lockout | ✅ | BCrypt 12. 5 tries, then 15 minutes. Race-safe |
| Access and refresh tokens | ✅ | 15-minute JWT in memory. Rotating HttpOnly cookie with reuse detection |
| 2FA | ✅ | Authenticator app (TOTP) with recovery codes, or emailed codes |
| Active sessions, login history, devices | ✅ | Security page |
| Rate limits | ✅ | Per IP and per customer for payments. One instance only |
| Secure headers, CSP, CORS, CSRF | ✅ | See SECURITY.md |
| Audit log with IP | ✅ | Append-only on PostgreSQL |
| Field encryption | ✅ | Phone numbers and TOTP secrets (AES-256-GCM) |
| Email and SMS delivery | ⚠️ | Email works with Resend or SMTP keys; otherwise codes appear on screen in demo mode. No SMS. The SMS/email alert channel switches are labels only |

### Fraud and operations
| Feature | Status | Notes |
|---|---|---|
| Rule engine (unusual amount, velocity, new device, takeover pattern, reported payees and more) | ✅ | 15 signals, tunable by admins |
| ML model | ⚠️ | Works with SHAP reasons, but trained on synthetic data unless you add the PaySim CSV |
| Review queue, approve or reject held payments | ✅ | |
| Fraud cases, money-flow network graph, simulation lab, ML monitoring | ✅ | |
| Admin search and audit log | ✅ | Transactions: text, status and risk combined. Audit log shows IPs |
| Notifications for every transaction | ✅ | Notification list plus live pop-ups |
| Support tickets and assistant | ⚠️ | Tickets are real. The assistant follows rules; it is not an AI |

### Missing (❌)
- Real bank rails, KYC, payouts, refunds of card top-ups back to the card
- SMS delivery, WebAuthn passkeys
- Running several backend instances (rate limits and live streams are in memory)

## 3. Hardcoded data, mocks, TODOs and dead code

- **Seeded data:** demo users (Demo Customer, Ravi, Meera, Lucky Prize Desk, admin, Priya Analyst), 12 merchants, a
  scam scenario and history. The public demo wipes and re-seeds them daily.
- **Shared demo logins** are published on purpose for the demo. Outside demo mode the app refuses the default admin password.
- **Illustrative UI text:** the landing page's terminal feed, "< 1 s" and "24 × 7" claims, and the static
  "Fraud Shield on" badges.
- **README badges** for tests and coverage were typed in, not generated.
- **TODO/FIXME comments:** none.
- **Dead code:** `BankTransactionRepository.findByReversalOf` is unused. Removed in this work: `TransactionService.statementCsv`,
  `BankTransactionRepository.findForAccountBetween`, `PinService.requireIfSet`.
- **Not enforced:** the virtual card "international" toggle.

## 4. Bugs and security issues found, and what happened to them

Found in the audit and **fixed** on this branch:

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
| Docker Compose exposed backend, Prometheus and Grafana on all interfaces | Bound to 127.0.0.1 |
| Card top-up credited 4 times when the checkout callback and webhook raced (found by a new test) | Lock, then re-read the row |
| CSV statements broke columns with grouped numbers ("1,250.50") | Plain numbers |

**Still open** (low risk, documented in SECURITY.md): a locked account's HTTP 423 confirms the email exists;
demo mode shows one-time codes; email stored in plain text; in-memory rate limits; OpenAPI docs public on the demo;
the balance list does not ask for the PIN; ML Python packages not pinned exactly.

**Fresh clone:** builds and passes all suites with Java 21 and Node 22. Things that trip people up: ports 8080, 5173,
5432 and 8000 must be free; `scripts/start.ps1` says Node 20 while the README says 22 (22 is right); ML training
rewrites the tracked `ml-service/models/metrics.json`.

## 5. Roadmap

Done on this branch (priority 1, correctness and security): paise ledger with database invariants, race-proof
lockouts and idempotency, rotating sessions, field encryption, audit IPs, security headers, Razorpay test top-ups,
statements, filters and the sessions page.

Next, in order:
1. **Operations:** set Razorpay test keys and `DATA_ENCRYPTION_KEY` on Render. Move off the free database before it
   expires (about 17 January 2027). Send logs and alerts to an external service.
2. **Scale-out:** Redis for rate limits and live-update fan-out; a distributed lock (ShedLock) for scheduled jobs.
3. **Auth:** WebAuthn passkeys; SMS codes; a generic message for locked accounts.
4. **Fraud:** retrain on analyst outcomes; train on PaySim by default; pin ML dependencies.
5. **Product polish:** enforce the card international toggle; link Beneficiaries in the menu; generate README
   badges from CI; remove `findByReversalOf`.
6. **Performance:** split the hot system cash account; remove the one-query-per-customer pattern in the admin
   customer list.
