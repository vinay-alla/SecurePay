# SecurePay — Payment App with Built-in Fraud Detection

**Pay anyone. Never get scammed.**

SecurePay is a full-stack payment app (in the style of UPI wallets) where every payment passes through a hybrid
fraud engine — hard limits, rules, behavioural analysis and machine learning — before any money moves. Every
decision comes with a plain-language explanation, and scam patterns such as fake "prize" requests, first-time
payees and reported scammers are flagged on screen before you enter your PIN.

> Learning and portfolio project. All money is virtual; no real payments are processed.

| Part | Stack | Folder |
|---|---|---|
| Backend API | Java 21, Spring Boot 3.4, Spring Security + JWT, Spring Data JPA, Flyway | [`backend/`](backend) |
| Database | H2 file database for local runs, PostgreSQL for Docker/deployment | [`backend/src/main/resources/db`](backend/src/main/resources/db) |
| Frontend | React 18, Vite, Tailwind CSS 4, Recharts (installable as a phone app) | [`frontend/`](frontend) |
| ML service | Python, scikit-learn, FastAPI | [`ml-service/`](ml-service) |

## Quick start (Windows)

Needs **Java 21**, **Node.js 20+** and (optionally) **Python 3.11+**:

```powershell
winget install EclipseAdoptium.Temurin.21.JDK
winget install OpenJS.NodeJS.LTS
winget install Python.Python.3.12
```

Then double-click **`start-securepay.cmd`** (or run `.\scripts\start.ps1`). It installs what is missing on the
first run (npm packages, Python environment, trained model, Maven via the bundled wrapper), starts the ML
service, backend and frontend in their own windows, and opens **http://localhost:5173**.
Stop everything with **`stop-securepay.cmd`** (or `.\scripts\stop.ps1`). Add `-NoMl` to run without the ML
service.

Demo logins and the demo payment PIN are local test values in [`.env.example`](.env.example) (also the defaults
in `backend/src/main/resources/application.yml`). Data is saved in `backend/data/`; delete that folder to reset
to the seeded demo data.

## What you can do

**Pay** — scan a QR code, or pay a Pay ID (`name@securepay`), mobile number or account number; see the verified
name, a scam warning if any, then approve with your payment PIN. Request money and split bills, pay bills and
recharges from verified billers, shop with virtual cards, and schedule recurring payments.

**Stay safe** — every payment gets a 0–100 risk score with the reasons that added points:

| Score | Decision |
|---|---|
| 0–29 | Approved instantly |
| 30–59 | One-time code (OTP) required |
| 60–79 | Held for a fraud analyst |
| 80–100 | Blocked and alerted |

Signals include: unusually large amount, rapid payments, first payment to someone, unrecognised device, odd
hours, recent failed attempts, recent password change (account takeover), draining the balance, possible
duplicate, money flowing back to the sender (round-tripping), brand-new card, **payee reported as a scammer by
other customers**, and **paying a money request from a stranger**, plus the ML model's fraud probability.
Hard limits (frozen account, balance, per-transaction/daily/monthly limits) can never be overridden.

Customers can block and report scammers (which warns everyone else and opens a case for analysts), freeze
accounts and cards, turn on two-step sign-in, manage trusted devices, and see a chat-style history per contact.

**Fraud operations (admin portal)** — live overview and system health, review queue for held payments, fraud
case management, support desk, transaction monitoring with reversals, fraud network graph, ML model
monitoring, a simulation lab with scripted attacks, tunable rules, append-only audit log, CSV reports and
ledger reconciliation.

**Engineering** — double-entry ledger, `BigDecimal` money, ordered row locks (no deadlocks), idempotency keys on
every money movement, ACID transactions, payment PIN with lockout, JWT with session revocation, rate limiting,
Flyway migrations, OpenAPI docs, 35 JUnit integration tests, Docker Compose and GitHub Actions CI.

## Try the fraud protection

Sign in as the demo customer:

1. **Home** shows a money request from *Lucky Prize Desk*, reported as a scammer by two customers. Open
   **Requests**: you get a red warning, and you can **Block & report**.
2. **Pay & transfer → Mobile**, enter Ravi's number `9876500002`, pay ₹250 with the PIN: approved, low score.
3. Pay the scam account's Pay ID (`lucky.prize@securepay`): a red "high-risk payee" warning, a tick box to
   confirm, and a higher score (OTP or hold).
4. Sign in as the admin and open **Fraud cases**, **Fraud network** or the **Simulation lab**.

## Run parts manually

```powershell
# Backend (port 8080) — Maven is downloaded by the wrapper
cd backend; .\mvnw.cmd spring-boot:run

# Frontend (port 5173)
cd frontend; npm install; npm run dev

# ML service (port 8000, optional; start the backend with $env:ML_ENABLED="true")
cd ml-service; python -m venv .venv; .venv\Scripts\pip install -r requirements.txt
.venv\Scripts\python training\generate_data.py; .venv\Scripts\python training\train.py
.venv\Scripts\python -m uvicorn api.main:app --port 8000
```

Tests: `cd backend; .\mvnw.cmd test`. API docs: http://localhost:8080/swagger-ui.html.

### Docker (PostgreSQL)

```powershell
copy .env.example .env    # then change the secrets
docker compose up --build
```

## Repository layout

```
backend/        Spring Boot API (controller, service, repository, model, security, fraud, ledger)
frontend/       React app (pages/customer, pages/admin, components, context, services)
ml-service/     training/ (synthetic data, model comparison) and api/ (FastAPI)
scripts/        start.ps1 / stop.ps1 for running everything locally
documentation/  Problem statement, architecture, database design, API reference
```

## Roadmap

- Real email/SMS delivery for codes (shown on screen in demo mode today) and authenticator-app 2FA
- Push notifications and offline support for the installed app
- Virtual international payments with FX rates
- Retrain the model on PaySim and from analyst case outcomes
- Testcontainers PostgreSQL tests; Redis for distributed rate limiting

See [`documentation/`](documentation) for design notes.
