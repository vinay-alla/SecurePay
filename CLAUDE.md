# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

SecurePay is a virtual-money payment app: every payment goes through a fraud engine before money moves. Read
`PROJECT_STATUS.md` (what works, what does not) and `SECURITY.md` before changing behaviour, and keep them true.

## Commands

Backend (`backend/`, Java 21, Maven wrapper; use `mvnw.cmd` in PowerShell):

```bash
./mvnw -B verify                                        # all tests + jacoco coverage in target/site/jacoco
./mvnw -B test -Dtest=FeatureTest                       # one class
./mvnw -B test -Dtest='FeatureTest#scheduledTransfer*'  # one test
./mvnw spring-boot:run                                  # http://localhost:8080, H2 file database in backend/data
```

The `Postgres*`, `Hosted*` and `Redis*` test classes start real PostgreSQL 18 and Redis servers with Testcontainers and
are skipped when Docker is not running.

Frontend (`frontend/`, Node 22): `npm ci`, `npm run dev` (port 5173, proxies `/api` to 8080), `npm run lint`,
`npm test`, `npm run build`. One file: `npx vitest run src/services/api.test.js`.

ML service (`ml-service/`, Python 3.12, virtualenv in `.venv`): `pip install -r requirements-dev.txt`,
`python training/train.py` (the tests need a trained model), `python -m pytest -q`, `uvicorn api.main:app --port 8000`.

Whole stack: `scripts/start.ps1` / `scripts/stop.ps1` on Windows, or `scripts/new-env.sh` (creates `.env`) and then
`docker compose up --build`. `node scripts/smoke-test.mjs http://localhost:8080` checks a running server that serves the
built web app (the compose stack: `SMOKE_VIA_NGINX=1 node scripts/smoke-test.mjs http://localhost:5173`); wait for
`/actuator/health/readiness` first, because seeding runs after the port opens.

## Architecture

**Payment pipeline.** Every way of paying (transfer, Pay ID, QR, card, bill, request, schedule, simulation lab) ends in
`TransactionService.process`: idempotency replay, row locks on both accounts in id order, `mandatoryCheck` (hard limits,
card rules), `RiskEngine` (rules + behaviour + ML probability over HTTP), then complete / ask for a code / hold for an
analyst / decline. Later steps (code entered, analyst approves) lock again and re-run `mandatoryCheck`. The ML service
is optional: if it is down or slow, scoring continues with rules only.

**Money.** Columns are whole paise (`BIGINT`); `Money.toPaise/toRupees` convert at the entity boundary and the API speaks
rupees. The ledger is double-entry and append-only. On PostgreSQL, triggers enforce that and check that an account's
balance equals its newest ledger entry, so never change a balance without a ledger entry.

**Database.** Flyway only (`ddl-auto: none`). Migrations in `db/migration` must run on both H2 (PostgreSQL mode) and
PostgreSQL; `db/vendor/postgresql` holds what H2 cannot do. Both folders share one version sequence. Applied migrations
are never edited. After a `PESSIMISTIC_WRITE` query, call `em.refresh`: an entity already in the session stays stale.

**Profiles.** `dev` (default) is H2 with a built-in JWT secret; `postgres` needs `JWT_SECRET` and either
`DATABASE_URL` (`postgres://...`, translated by `DatabaseUrlConfig`) or `DB_URL`. All settings are typed in
`SecurePayProperties` and documented in `.env.example`.

**Sessions.** 15-minute JWT in browser memory plus a rotating HttpOnly refresh cookie (`SessionService`). Cookie
endpoints need the `X-SecurePay-Client` header and an allowed origin. `frontend/src/services/api.js` refreshes once on a
401 and handles idempotency keys.

**Passkeys.** `PasskeyService` (Yubico library) stores one-time challenges in the database and is tied to `APP_URL`; a
passkey sign-in skips the 2FA step because the device verifies the person.

**Several servers.** `REDIS_URL` is optional: `SharedRedis` backs `RateLimiter` and `LiveUpdates`, and both must keep
working in memory when it is unset or down. Timed jobs carry `@SchedulerLock`; their lock rows live in `shedlock`.

**Live updates.** `LiveChangeListener` sends them after commit through `LiveUpdates` (Server-Sent Events). Messages
name a topic and carry no balances; pages re-fetch via `useLive([...topics], reload)`.

**Public demo.** `main` auto-deploys to Render; steps that need the owner's accounts are in `OWNER_TODO.md`. With
`SECUREPAY_PUBLIC_DEMO=true`, `DemoResetService` truncates every table except its keep-list daily and re-seeds with
`DataSeeder`; a new table that must survive has to join that list, and `DemoAccounts.guard` stops visitors changing the
shared logins.

**Serving.** The root `Dockerfile` puts the React build inside Spring Boot (one origin, used by Render);
`docker-compose.yml` serves it from nginx instead. A new browser capability or external origin usually needs a change in
`SecurityHeaders` (CSP, Permissions-Policy).

## Tests

Backend tests import `TestClockConfig`, which fixes "now" at noon IST on 15 June 2026 and supplies the in-memory database
URL; time-dependent code must use the injected `Clock`. The scheduler is off in tests, so call the service directly.
Races are covered by `MoneySafetyCases`, which runs on both H2 and PostgreSQL.
