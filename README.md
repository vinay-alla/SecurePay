<div align="center">

# SecurePay

**Pay anyone. Never get scammed.**

A full-stack payment app where every payment passes through a hybrid fraud engine (hard limits, rules,
behavioural analysis and machine learning) before any money moves, and every decision is explained in plain words.

[![CI](https://github.com/vinay-alla/SecurePay/actions/workflows/ci.yml/badge.svg)](https://github.com/vinay-alla/SecurePay/actions/workflows/ci.yml)
![Backend coverage](https://img.shields.io/badge/backend%20coverage-83%25-brightgreen)
![Tests](https://img.shields.io/badge/tests-67%20passing-brightgreen)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4-6db33f)
![React 18](https://img.shields.io/badge/React-18-61dafb)
![scikit-learn](https://img.shields.io/badge/ML-scikit--learn-f7931e)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

<img src="docs/screenshots/landing.png" alt="SecurePay landing page" width="860">

</div>

> Learning and portfolio project. All money is virtual; no real payments are processed.

## Highlights

- **Hybrid, explainable fraud engine.** 15 signals (velocity, new device, account-takeover pattern, balance drain,
  round-tripping, payee reported by other customers, …) plus a Random Forest model produce a 0–100 risk score.
  The score decides: approve, ask for an OTP, hold for an analyst, or block. Every point is shown to the
  customer and the analyst as a readable reason.
- **Money that can't go wrong.** Double-entry ledger, `BigDecimal` amounts, pessimistic row locks taken in a fixed
  order (no deadlocks), idempotency keys on every money movement, and a reconciliation check that proves debits
  equal credits. In a test of 20 simultaneous payments from one account, **no balance ever went negative**.
- **Measured performance.** 1,000 payments through the full pipeline at **43 payments/s**, p95 **289 ms**,
  **0 errors** on a laptop. Profiling found and fixed a 2-second IPv6 stall and a 216 ms PIN hash
  ([details](documentation/performance.md)).
- **A real product, not a demo form.** Pay by QR, Pay ID, phone number or account number; money requests,
  contacts, bills, virtual cards, scheduled payments, budgets; payment PIN with lockout; 2-step sign-in;
  installable PWA; English, Telugu and Hindi; light and dark themes.
- **Fraud operations console.** Live overview, review queue, case management, money-flow network graph
  (breadth-first search), ML monitoring with confusion matrices, attack simulation lab, tunable rules and an
  append-only audit log.
- **Engineered like production.** 106 REST endpoints with OpenAPI docs, 24 tables under Flyway migrations, JWT
  with server-side session revocation, rate limiting, 67 automated tests across three languages, GitHub Actions
  CI, CodeQL scanning, Dependabot and Docker Compose with PostgreSQL.

## Screenshots

| Customer app | Scam warning at the moment of payment |
|---|---|
| <img src="docs/screenshots/customer-home.png" alt="Customer home"> | <img src="docs/screenshots/customer-scam-warning.png" alt="PIN pad warning about a reported scammer"> |
| **Money request from a reported scammer** | **Analyst review queue with explained risk score** |
| <img src="docs/screenshots/customer-requests.png" alt="Requests with scam warning"> | <img src="docs/screenshots/admin-review.png" alt="Review queue"> |
| **Fraud network: round-tripping detected** | **ML monitoring: three models compared** |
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
    subgraph Backend["Spring Boot 3.4 (Java 21)"]
        SEC["Spring Security<br/>JWT, rate limit, PIN"]
        PAY["Payment services<br/>Pay IDs, requests, cards, bills"]
        RISK["Risk engine<br/>limits, rules, behaviour"]
        LEDGER["Double-entry ledger<br/>row locks, idempotency"]
        OPS["Fraud ops<br/>cases, network, audit"]
    end
    ML["ML service<br/>FastAPI + scikit-learn"]
    DB[("PostgreSQL / H2<br/>Flyway migrations")]

    UI -->|REST + JWT| SEC --> PAY --> RISK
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
| Throughput, 10 concurrent clients | **43 payments/s**, p50 232 ms, p95 289 ms, 0 errors | [`scripts/benchmark.py`](scripts/benchmark.py), 1,000 payments |
| Single-client latency | p50 **82 ms**, p95 106 ms | same, 200 payments |
| Concurrency safety | 20 simultaneous payments from one account: never negative, every rupee accounted for | contention test |
| Ledger integrity | debits = credits after every run | reconciliation endpoint |
| ML model (Random Forest) | precision **81%**, recall 63%, PR-AUC **0.79**, false-positive rate **0.3%** | 15,000-row held-out test set |
| Backend test coverage | **83% of lines** (JaCoCo) | `mvnw verify` in CI |

The model was chosen over Logistic Regression (precision 20%) and Isolation Forest (PR-AUC 0.42) by PR-AUC,
the right metric for rare-event data where accuracy is misleading. It is one signal among fifteen: rules catch
the clear-cut patterns, the model scores the grey area. Training data is synthetic, generated with realistic
fraud patterns (see [`ml-service/training`](ml-service/training)).

## Quick start (Windows)

Needs **Java 21**, **Node.js 20+** and (optionally) **Python 3.11+**:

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

### Docker (PostgreSQL)

```powershell
copy .env.example .env    # then change the secrets
docker compose up --build
```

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

| Suite | Tests | What it covers |
|---|---|---|
| Backend (JUnit 5, Spring Boot Test, MockMvc) | 41 | payment pipeline, every risk rule, PIN lockout, concurrency, idempotency, reversals, simulations, HTTP end to end |
| Frontend (Vitest, Testing Library) | 19 | API client, QR parsing, risk panel, PIN pad warnings and retries |
| ML service (pytest) | 7 | API contract, input validation, model sanity |

```powershell
cd backend; .\mvnw.cmd verify       # tests + coverage report in target/site/jacoco
cd frontend; npm test
cd ml-service; .venv\Scripts\python -m pytest
```

GitHub Actions runs all three suites on every push and publishes the coverage summary; CodeQL scans Java,
JavaScript and Python weekly.

## Security design

- Passwords: BCrypt cost 12. Payment PINs: BCrypt cost 10 plus a 3-attempt, 30-minute lockout (a PIN has at most
  10⁶ values, so the lockout is the real defence).
- Stateless JWT with a token-version claim: "sign out everywhere" and password changes revoke all sessions.
- Login rate limiting, account lockout after failed logins, new-device alerts, optional 2-step sign-in.
- The PIN is required for every outgoing payment and cannot be changed without the login password.
- Idempotency keys make retries safe; an append-only audit log records every sensitive action.
- No secrets in the repository: everything sensitive is an environment variable with local-only defaults.

## Repository layout

```
backend/        Spring Boot API: controller, service, fraud (risk engine), ledger, security, repository, model
frontend/       React app: pages/customer, pages/admin, components, context, services
ml-service/     training/ (synthetic data, model comparison) and api/ (FastAPI)
scripts/        start/stop scripts and the load-test benchmark
documentation/  problem statement, architecture, database design, API reference, performance
docs/           screenshots
```

More detail: [architecture](documentation/architecture.md) · [database design](documentation/database-design.md) ·
[API reference](documentation/api-documentation.md) · [performance](documentation/performance.md) ·
API explorer at http://localhost:8080/swagger-ui.html when running.

## Roadmap

- Real email/SMS delivery for codes (shown on screen in demo mode today) and authenticator-app 2FA
- Retrain the model on the public PaySim dataset and on analyst case outcomes (feedback loop)
- Testcontainers PostgreSQL tests; Redis for distributed rate limiting; Kafka for alert fan-out

## License

[MIT](LICENSE)
