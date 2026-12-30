<div align="center">

# SecurePay

**Pay anyone. Never get scammed.**

A full-stack payment app where every payment passes through a hybrid fraud engine (hard limits, rules,
behavioural analysis and machine learning) before any money moves, and every decision is explained in plain words.

[![CI](https://github.com/vinay-alla/SecurePay/actions/workflows/ci.yml/badge.svg)](https://github.com/vinay-alla/SecurePay/actions/workflows/ci.yml)
![Backend coverage](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fvinay-alla%2FSecurePay%2Fbadges%2Fcoverage.json)
![Tests](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fvinay-alla%2FSecurePay%2Fbadges%2Ftests.json)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot 3.5](https://img.shields.io/badge/Spring%20Boot-3.5-6db33f)
![React 18](https://img.shields.io/badge/React-18-61dafb)
![LightGBM](https://img.shields.io/badge/ML-LightGBM%20%2B%20SHAP-f7931e)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

[![Deploy to Render](https://render.com/images/deploy-to-render-button.svg)](https://render.com/deploy?repo=https://github.com/vinay-alla/SecurePay)
**[Open the live demo](https://securepay-d72d.onrender.com)** · demo logins are on the sign-in page · after a quiet spell the first visit takes about a minute

<img src="docs/demo.gif" alt="An analyst runs an attack in the simulation lab; the payment is blocked with score 100 and the analyst reviews the case with rule and SHAP reasons" width="880">

<sub>One minute: attack simulation lab → payment blocked (score 100) → analyst reviews the rule and SHAP reasons and resolves the case.</sub>

</div>

> Learning and portfolio project. All money is virtual; no real payments are processed.

## Highlights

- **Hybrid, explainable fraud engine.** 15 signals (velocity, new device, account-takeover pattern, balance drain,
  round-tripping, payee reported by other customers, …) plus a LightGBM model produce a 0–100 risk score.
  The score decides: approve, ask for an OTP, hold for an analyst, or block. Every point is shown to the
  customer and the analyst as a readable reason, and the model's top three reasons come from exact TreeSHAP.
- **Money that can't go wrong.** Double-entry ledger in whole paise (`BIGINT`, never floats), database checks that
  block negative balances and ledger edits, pessimistic row locks taken in a fixed
  order (no deadlocks), idempotency keys on every money movement, and a reconciliation check that proves debits
  equal credits. In a test of 20 simultaneous payments from one account, **no balance ever went negative**.
- **Measured and profiled.** On PostgreSQL with 50 concurrent users: **161 payments/s**, p50 **213 ms**, 0 errors
  (up from 69/s). Java Flight Recorder showed 72% of CPU in the PIN hash; the fix and the next bottleneck are in
  [performance.md](documentation/performance.md). Prometheus + Grafana dashboard included.
- **A real product, not a demo form.** Pay by QR, Pay ID, phone number or account number; money requests,
  contacts, bills, virtual cards, scheduled payments, budgets; payment PIN with lockout; passkey sign-in, emailed
  one-time codes and authenticator-app (TOTP) sign-in with recovery codes;
  installable PWA; English, Telugu and Hindi; light and dark themes.
- **Live, without refreshing.** Payments, money requests, alerts, support replies and fraud cases appear on every open
  screen as they happen, over Server-Sent Events. Updates are sent only after the database commit, carry no balances,
  and stop at once when a session is revoked; browsers reconnect by themselves and catch up.
- **Fraud operations console.** Live overview, review queue, case management, money-flow network graph
  (breadth-first search), ML monitoring with confusion matrices, attack simulation lab, tunable rules and an
  append-only audit log.
- **Engineered like production.** 110+ REST endpoints with OpenAPI docs, Flyway migrations, 15-minute JWTs with
  rotating HttpOnly refresh cookies and stolen-token detection, Razorpay test-mode card top-ups with signed webhooks,
  PDF/CSV statements, field encryption, per-IP rate limits, optional Redis for several servers, automated tests in three languages, GitHub Actions CI, CodeQL,
  Dependabot, Docker Compose with PostgreSQL, Prometheus and Grafana, and a one-click Render Blueprint with a
  public demo mode that resets itself daily.

## Screenshots

| Customer app | Scam warning at the moment of payment |
|---|---|
| <img src="docs/screenshots/customer-home.png" alt="Customer home"> | <img src="docs/screenshots/customer-scam-warning.png" alt="PIN pad warning about a reported scammer"> |
| **Money request from a reported scammer** | **Analyst review queue with explained risk score** |
| <img src="docs/screenshots/customer-requests.png" alt="Requests with scam warning"> | <img src="docs/screenshots/admin-review.png" alt="Review queue"> |
| **Fraud network: round-tripping detected** | **ML monitoring: four models compared** |
| <img src="docs/screenshots/admin-network.png" alt="Fraud network graph"> | <img src="docs/screenshots/admin-ml.png" alt="ML monitoring"> |
| **Fraud operations overview** | **Fraud cases, highest priority first** |
| <img src="docs/screenshots/admin-overview.png" alt="Admin overview"> | <img src="docs/screenshots/admin-cases.png" alt="Fraud cases"> |

<details>
<summary>Mobile and more</summary>

| Home (phone) | Requests (phone) | Tunable fraud rules |
|---|---|---|
| <img src="docs/screenshots/mobile-home.png" alt="Mobile home" width="260"> | <img src="docs/screenshots/mobile-requests.png" alt="Mobile requests" width="260"> | <img src="docs/screenshots/admin-rules.png" alt="Fraud rules"> |

</details>

## Architecture

```mermaid
flowchart LR
    subgraph Client
        UI["React 18 PWA<br/>customer app + admin console"]
    end
    subgraph Backend["Spring Boot 3.5 (Java 21)"]
        SEC["Spring Security<br/>JWT, rate limit, PIN"]
        PAY["Payment services<br/>Pay IDs, requests, cards, bills"]
        RISK["Risk engine<br/>limits, rules, behaviour"]
        LEDGER["Double-entry ledger<br/>row locks, idempotency"]
        OPS["Fraud ops<br/>cases, network, audit"]
    end
    ML["ML service<br/>FastAPI + LightGBM + SHAP"]
    DB[("PostgreSQL / H2<br/>Flyway migrations")]

    UI -->|REST + JWT| SEC
    LIVE["Live updates<br/>sent after commit"] -->|Server-Sent Events| UI
    LEDGER --> LIVE
    SEC --> PAY --> RISK
    RISK -->|features| ML
    ML -->|fraud probability| RISK
    RISK --> LEDGER --> DB
    OPS --> DB
    UI -->|admin| OPS
```

### What happens when you pay

```mermaid
sequenceDiagram
    participant C as Customer
    participant API as Backend
    participant R as Risk engine
    participant M as ML service
    participant L as Ledger
    C->>API: POST /api/pay (amount, payee, X-Payment-Pin, Idempotency-Key)
    API->>API: verify JWT, PIN (3 strikes = 30 min lock), replay check
    API->>L: lock both accounts in id order
    API->>R: hard limits (frozen, balance, daily/monthly)
    R->>R: 14 behavioural and rule signals
    R->>M: transaction features
    M-->>R: fraud probability (adds up to 30 points)
    alt score below 30
        R->>L: post debit and credit, COMPLETED
    else 30 to 59
        R-->>C: OTP required (PENDING_VERIFICATION)
    else 60 to 79
        R->>L: reserve funds, HELD for an analyst, case opened
    else 80 or more
        R-->>C: DECLINED, alert and case opened
    end
    API-->>C: result + every reason in plain words
```

| Score | Decision |
|---|---|
| 0–29 | Approved instantly |
| 30–59 | One-time code (OTP) required |
| 60–79 | Held for a fraud analyst, funds reserved |
| 80–100 | Blocked, customer alerted, case opened |

Hard limits (frozen account, insufficient balance, per-transaction, daily and monthly limits) are checked first and
can never be overridden by a low score.

## Measured results

| What | Result | How |
|---|---|---|
| Throughput, PostgreSQL, 50 concurrent users | **161 payments/s**, p50 213 ms, p95 1,015 ms, 0 errors | [`scripts/benchmark.py`](scripts/benchmark.py), 2,000 payments |
| Sustained load | 20,000 payments at **147/s**, p99 1.7 s, 0 errors | same |
| Single-client latency | p50 **32 ms**, p95 48 ms | same, 200 payments |
| Concurrency safety | 20 simultaneous payments from one account: never negative, every rupee accounted for | contention test |
| Ledger integrity | debits = credits after every run | reconciliation endpoint |
| ML model (LightGBM, tuned threshold) | recall **78%** at **0.88%** false positives, PR-AUC **0.79** (Random Forest at 0.5: recall 68%) | 40,000-row held-out test set |
| Backend test coverage | the badge at the top, from the latest run on `main` | JaCoCo line coverage in CI |

Four models are trained (Logistic Regression, Random Forest, Isolation Forest, LightGBM with class weighting).
Each one's decision threshold is tuned on a validation split for the **highest recall at ≤1% false positives**,
and the best is kept:

| Model | Precision | Recall | PR-AUC | False positives |
|---|---|---|---|---|
| Before: Random Forest at 0.5 | 75% | 68% | 0.775 | 0.45% |
| **After: LightGBM, tuned threshold** | 64% | **78%** | **0.794** | 0.88% |
| Random Forest, tuned threshold | 64% | 77% | 0.775 | 0.89% |
| Logistic Regression | 56% | 61% | 0.638 | 0.97% |
| Isolation Forest (unsupervised) | 47% | 39% | 0.415 | 0.91% |

Training uses the public [PaySim](https://www.kaggle.com/datasets/ealaxi/paysim1) dataset when
`ml-service/datasets/paysim.csv` is present (mapped onto the same features, time-based split) and falls back to
a synthetic dataset with realistic fraud patterns. The numbers above are on the synthetic data. The model is one
signal among fifteen: rules catch the clear-cut patterns, the model scores the grey area. See
[`ml-service`](ml-service).

## Quick start (Windows)

Needs **Java 21**, **Node.js 22+** and (optionally) **Python 3.11+**:

```powershell
winget install EclipseAdoptium.Temurin.21.JDK
winget install OpenJS.NodeJS.LTS
winget install Python.Python.3.12
```

Then double-click **`start-securepay.cmd`** (or run `.\scripts\start.ps1`). The first run installs what is
missing (npm packages, Python environment, trained model, Maven via the bundled wrapper); later runs start in
seconds. It opens **http://localhost:5173**. Stop everything with **`stop-securepay.cmd`**.

Demo logins and the demo payment PIN are local test values in [`.env.example`](.env.example). Data is saved in
`backend/data/`; delete that folder to reset to the seeded demo data.

### Docker (PostgreSQL, Prometheus, Grafana)

```powershell
.\scripts\new-env.ps1     # writes .env with fresh random secrets
docker compose up --build
```

Give Docker at least 4 GB of memory. With 2 GB (check `memory=` in `%USERPROFILE%\.wslconfig`) the full stack stalls; there,
build one image at a time and leave out `prometheus` and `grafana`.

Prometheus runs on http://localhost:9090 and Grafana on http://localhost:3000 with the provisioned
**SecurePay: payments and fraud** dashboard (payment latency, risk-score distribution, block rate, ML fallback
rate, connection pool).

## Deploy your own public demo (Render, free plan)

1. Fork the repo, then **New → Blueprint** in Render (or the Deploy button above). [`render.yaml`](render.yaml)
   creates PostgreSQL, the app (Spring Boot serving the React build, one origin) and the ML service.
2. After the first deploy, paste the ML service's URL into the app's `ML_URL` variable.
3. Optional: set Razorpay **test** keys (`RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`; webhook
   URL `https://your-app.onrender.com/api/webhooks/razorpay`) to turn on card top-ups.
   Optional: set `RESEND_API_KEY` and `MAIL_FROM` to email one-time codes and security alerts (`SMTP_*` works too, but
   not on Render's free plan, which blocks mail ports). Without them codes are shown on screen, and addresses on test domains (`.local`, `.test`) always see them on screen.
4. Check the live site end to end (health, web app, sign-in, ML reachable, a fraud scenario declined):

   ```powershell
   $env:REQUIRE_ML=1; $env:SMOKE_WAIT_SECONDS=300; node scripts/smoke-test.mjs https://your-app.onrender.com
   ```

Public demo mode (`SECUREPAY_PUBLIC_DEMO=true`) adds a banner with click-to-fill demo logins, wipes and re-seeds
all data daily at 03:00 IST (or at the next wake-up, if the app was asleep then), rate-limits every API call per IP, and protects the shared logins: nobody can change
their password, PIN or 2-step settings or lock them out. Free services sleep after 15 idle minutes, so the first
visit waits while the app starts; if an error page appears, reload after a minute. The image is built to start with little
CPU (class archive and quick compiler, see `Dockerfile`). The ML service sleeps too: until it wakes, payments are scored by rules and behaviour only.

## Try the fraud protection

Sign in as the demo customer:

1. **Home** shows a money request from *Lucky Prize Desk*, reported as a scammer by two customers. **Requests**
   shows a red warning, and tapping **Pay** repeats it on the PIN pad. Use **Block & report** instead.
2. **Pay & transfer → Mobile**, enter Ravi's number `9876500002` and pay ₹250 with the PIN: approved, low score.
3. Pay the scam account's Pay ID (`lucky.prize@securepay`): a "high-risk payee" warning, a confirmation tick box
   and a higher score (OTP or hold).
4. Sign in as the admin. In the **Simulation lab**, run *Round-tripping*, then **View network** to see the loop
   highlighted; run *Account takeover* and find the blocked payment in **Fraud cases**.

## Tests and CI

The number of tests and the coverage in the badges above are written by CI from its own reports
([`scripts/badges.mjs`](scripts/badges.mjs)).

| Suite | What it covers |
|---|---|
| Backend (JUnit 5, Spring Boot Test, MockMvc) | passkeys (with a software authenticator), two servers sharing Redis and PostgreSQL, concurrent-transfer safety on H2 and PostgreSQL, sessions and token rotation, Razorpay signatures and exactly-once credit, statements, payment pipeline, live updates over real HTTP (who is told what, nothing on rollback, streams end on sign-out), every risk rule (including the night-time rule), PostgreSQL 18 via Testcontainers (migrations, row locks under concurrent payments, demo reset), PIN lockout and cache, concurrency, idempotency, reversals, simulations, TOTP (RFC 6238 vectors, replay, recovery codes), demo reset, rate limits, HTTP end to end |
| Frontend (Vitest, Testing Library) | API client (refresh, retry, idempotency keys), history filters, live stream (reconnect, fallback, burst handling), crash handling, QR parsing, risk panel with SHAP reasons, PIN pad, demo banner |
| ML service (pytest) | exact package versions, API contract, SHAP reasons, PaySim mapping, threshold tuning, end-to-end training |

```powershell
cd backend; .\mvnw.cmd verify       # tests + coverage report in target/site/jacoco
cd frontend; npm run lint; npm test
cd ml-service; .venv\Scripts\python -m pytest
```

GitHub Actions runs all three suites and ESLint on every push and publishes the coverage summary. A fourth job
builds the exact Docker images Render deploys, starts them against PostgreSQL 18 with the `render.yaml` settings
and runs [`scripts/smoke-test.mjs`](scripts/smoke-test.mjs): readiness, the web app and deep links, sign-in for
both demo roles, the backend reaching the ML service, and an account-takeover simulation being declined. CodeQL
scans Java, JavaScript and Python weekly.

## Security design

Full list of measures, how each is tested, and an OWASP Top 10 self-audit: **[SECURITY.md](SECURITY.md)**.
Feature status, known gaps and roadmap: **[PROJECT_STATUS.md](PROJECT_STATUS.md)**. Steps only the owner can do (keys,
accounts): [OWNER_TODO.md](OWNER_TODO.md).

- Passwords: BCrypt cost 12, lockout after 5 tries (race-safe), timing-safe sign-in. Payment PIN on every payment.
- 15-minute access token in memory; rotating refresh token in an HttpOnly, SameSite=Strict cookie; reuse ends the
  session and alerts the owner. Customers can see and end their active sessions.
- Passkeys (WebAuthn, person checked by the device), or 2FA by authenticator app (TOTP, encrypted secret, recovery
  codes) or emailed code. Security alerts by email when mail is configured.
- Rate limits per IP and per customer for payments; CSP and secure headers; CORS locked to configured origins.
- Phone numbers and TOTP secrets encrypted with AES-256-GCM; append-only audit log with IP addresses.
- Razorpay in **test mode only**: live keys are refused at startup; checkout and webhook signatures are verified.

## Repository layout

```
backend/        Spring Boot API: controller, service, fraud (risk engine), ledger, security, repository, model
frontend/       React app: pages/customer, pages/admin, components, context, services
ml-service/     training/ (PaySim mapping, synthetic data, model comparison) and api/ (FastAPI + SHAP)
observability/  Prometheus config and the provisioned Grafana dashboard
scripts/        start/stop scripts, the load-test benchmark and the deploy smoke test
documentation/  problem statement, architecture, database design, API reference, performance
docs/           screenshots, the demo GIF and the database move guide
Dockerfile      all-in-one image for hosting (React build served by Spring Boot); render.yaml deploys it
```

More detail: [architecture](documentation/architecture.md) · [database design](documentation/database-design.md) ·
[API reference](documentation/api-documentation.md) · [performance](documentation/performance.md) ·
API explorer at http://localhost:8080/swagger-ui.html when running.

## Roadmap

- Retrain on analyst decisions automatically (today: download them and run `train.py --feedback`); SMS delivery for codes
- Hot merchant accounts: append-only credits with asynchronous balance aggregation (the next bottleneck)
- Log shipping and alerting to an external service

## License

[MIT](LICENSE)
