# SecurePay — Intelligent Banking and Fraud Detection

**Smarter Transactions. Safer Banking. Intelligent Fraud Prevention.**

SecurePay is a full-stack, simulated digital banking platform. Every payment goes through a hybrid fraud
engine (rules + behavioural analysis + machine learning) that produces an **explainable 0–100 risk score** and
decides whether to approve, ask for an OTP, hold for an analyst, or decline.

> Virtual money only. This is a learning and portfolio project, not a production bank.

| Part | Stack | Folder |
|---|---|---|
| Backend API | Java 21, Spring Boot 3.4, Spring Security + JWT, Spring Data JPA, Flyway | [`backend/`](backend) |
| Database | PostgreSQL (H2 in PostgreSQL mode for zero-setup local dev) | [`backend/src/main/resources/db`](backend/src/main/resources/db) |
| Frontend | React 18, Vite, Tailwind CSS 4, Recharts | [`frontend/`](frontend) |
| ML service | Python, scikit-learn, FastAPI | [`ml-service/`](ml-service) |

## What is implemented

**Security and sign-in** — registration with password-strength rules, email verification, optional two-step
sign-in with one-time codes, forgot/reset password, lockout after 5 failed logins, per-IP rate limiting,
"sign out everywhere" (token revocation; password changes revoke every other session), trusted-device
management, new-device alerts, login history.

**Banking** — savings/current accounts, virtual deposits and withdrawals, person-to-person transfers,
bill payments to registered billers, merchant payments, QR pay (scan with the camera or paste a link, and a
personal "receive" QR), virtual debit cards (freeze, online/international switches, per-card limits),
scheduled and recurring transfers run by a background job, customer-set per-transaction/daily/monthly limits,
CSV statements, emergency account freeze.

**Fraud prevention** — 0–100 explainable risk score from 12 configurable rules (including circular fund flow
and new-card checks), behavioural baseline and the ML model; OTP for medium risk (with resend), analyst hold
for high, decline for critical; funds reserved while a decision is pending and released automatically if an
OTP expires; notifications with simulated email/SMS channels.

**Planning and help** — 30-day and 6-month analytics, a financial health score with advice, monthly
category budgets with 80%/100% alerts, savings goals, an FAQ + rule-based assistant that can also look up
your balances and latest flagged payment, support tickets, and transaction disputes that open fraud cases.

**Fraud operations (admin)** — live overview with system health (database, ML service, scheduler), review
queue, fraud case management (priority queue, assignment, investigation notes, resolution, optional
freezing, analyst-feedback precision), support desk, transaction monitoring with reversals, fraud network
graph (BFS over money flows with round-tripping/fan-in findings), ML monitoring (model comparison and
confusion matrices), a fraud simulation lab with five scripted attack scenarios, editable rules, audit log,
CSV reports and one-click ledger reconciliation.

**Experience** — responsive layout with a mobile drawer, dark mode, English/Telugu/Hindi navigation,
toasts and accessible dialogs instead of browser pop-ups, skeleton loading, keyboard focus styles.

**Engineering** — double-entry ledger, `BigDecimal` money, pessimistic row locks taken in a fixed order (no
deadlocks), idempotency keys on every money movement (including scheduler runs), ACID transactions,
mandatory checks that ML can never override, ML fault tolerance, Flyway migrations, OpenAPI docs,
27 JUnit integration tests, Docker Compose, GitHub Actions CI.

## Risk decision bands

| Score | Level | Action |
|---|---|---|
| 0–29 | Low | Approve |
| 30–59 | Medium | OTP verification (funds held meanwhile) |
| 60–79 | High | Hold for fraud analyst review |
| 80–100 | Critical | Decline and alert |

Thresholds and rule points are editable at runtime in **Admin → Fraud rules**.

## Run it locally

### 1. Prerequisites

- **JDK 21** and **Maven 3.9+** for the backend
  (on Windows: `winget install EclipseAdoptium.Temurin.21.JDK` and `winget install Apache.Maven`, then open a new terminal)
- **Node.js 20+** for the frontend
- **Python 3.11+** for the ML service (optional; the backend works without it)

No database install is needed for local development: the `dev` profile uses an in-memory H2 database.

### 2. Backend (port 8080)

```bash
cd backend
mvn spring-boot:run
```

- Swagger UI: http://localhost:8080/swagger-ui.html
- H2 console: http://localhost:8080/h2-console (JDBC URL `jdbc:h2:mem:securepay`, user `sa`)
- Demo admin and customer accounts are seeded on start-up. Their emails and passwords are the
  `securepay.seed.*` values in `backend/src/main/resources/application.yml` (override them with the
  variables shown in `.env.example`). The data resets every restart in `dev` mode.

Run the tests with `mvn test`.

### 3. Frontend (port 5173)

```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173. Vite forwards `/api` to the backend.

### 4. ML service (port 8000, optional)

```bash
cd ml-service
python -m venv .venv
.venv\Scripts\activate          # macOS/Linux: source .venv/bin/activate
pip install -r requirements.txt
python training/generate_data.py
python training/train.py
uvicorn api.main:app --port 8000
```

Then start the backend with `ML_ENABLED=true` (PowerShell: `$env:ML_ENABLED="true"; mvn spring-boot:run`).

### Everything with Docker

```bash
cp .env.example .env    # then edit the secrets
docker compose up --build
```

## Try the fraud engine

Sign in as the seeded demo customer. It has four weeks of normal spending (average about ₹1,500) to two
payees, Ravi Kumar and Meera Shop (their account numbers are in the transaction history). Your browser starts
as an untrusted device (+15). Register a second customer in another browser to get a "new" account number.

| Try this | Score | Result |
|---|---|---|
| Send ₹1,000 to Ravi | 15 | Low → completed |
| Send ₹3,000 to the new account | 20 + 15 = 35 | Medium → OTP (code shown in demo mode); verifying trusts this browser |
| From a private window, send ₹30,000 to the new account | 25 + 20 + 15 = 60 | High → held; approve or reject it in the admin portal |
| Change your password, then from a private window send ₹5,000 to an account you have never paid | 25 + 20 + 15 + 20 = 80 | Critical → declined |
| Press Send twice on the same payment | – | Second request returns the first result (idempotency) |

Scores above are with the ML service off (the default). With `ML_ENABLED=true` the model adds up to 30
points, so for example the ₹30,000 case typically scores above 80 and is declined. Rapid repeated tests also
trigger the velocity and recent-failure rules, which is the engine working as intended.

## Repository layout

```
backend/        Spring Boot API (controller, service, repository, model, security, fraud, ledger, exception)
frontend/       React app (pages/customer, pages/admin, components, services)
ml-service/     training/ (data generation, model comparison) and api/ (FastAPI)
database/       Notes on migrations and seed data
documentation/  Problem statement, architecture, database design, API reference
```

## Roadmap (next versions)

- Real email/SMS delivery (codes are shown on screen in demo mode today) and authenticator-app (TOTP) 2FA
- Virtual international payments with FX rates
- Train on PaySim and retrain from analyst case outcomes
- Testcontainers-based PostgreSQL integration tests; Redis for distributed rate limiting
- Real-time admin dashboard via WebSockets or Server-Sent Events; full translation of every page

See [`documentation/`](documentation) for the design notes.
