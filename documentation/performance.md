# Performance and integrity benchmark

Measured with [`scripts/benchmark.py`](../scripts/benchmark.py) against the full stack on one machine:
Spring Boot backend, **PostgreSQL 16**, the Python ML service (LightGBM + SHAP), and Prometheus scraping
metrics. Every payment goes through the complete pipeline: JWT authentication, payment-PIN check, limits,
the rule engine and behavioural checks, a call to the ML service, double-entry ledger posting with row
locks, alerts and audit logging.

**Machine:** consumer laptop, AMD Ryzen (Zen 3+, family 25), Windows 10, everything local.
**Date:** December 2026.

## Results (PostgreSQL, 50 concurrent users)

| Scenario | Result |
|---|---|
| 2,000 payments, 50 concurrent users | **161 payments/s**, latency p50 **213 ms**, p95 1,015 ms, **0 errors** |
| 20,000 payments, 50 concurrent users (2¼ minutes sustained) | **147 payments/s**, p50 **200 ms**, p95 1,022 ms, p99 1,700 ms, **0 errors** |
| 200 payments, 1 user (no queueing) | latency p50 **32 ms**, p95 48 ms |
| 20 simultaneous payments of ₹100 from one account holding ₹1,000 | never overdrawn; the excess refused; **every rupee accounted for** |
| Ledger reconciliation after all runs | **balanced**: total debits = total credits, 0 discrepancies |

Outcome mix: the benchmark fires payments far faster than any person, so after the first few payments per
customer the velocity rule escalates them to OTP verification (`PENDING_VERIFICATION`). The payments are still
fully processed and scored; that is the fraud engine working, not an error.

## Profiling: what was slow and what was fixed

Same benchmark (2,000 payments, 50 users, fresh PostgreSQL database for each run). CPU was profiled with
Java Flight Recorder (`-XX:StartFlightRecording`, samples attributed to the first `com.securepay` frame);
wall-clock time per stage comes from the Micrometer timers that now feed Grafana.

| Step | Throughput | p50 | p95 | What the profile showed |
|---|---|---|---|---|
| Baseline on PostgreSQL | 69 /s | 639 ms | 1,225 ms | **72% of CPU in `PinService.authorize`** (BCrypt on every payment). `RiskEngine` and `LedgerService` were under 1% of CPU; the whole payment pipeline (locks + risk + ledger) took 52 ms of a 680 ms request. |
| Fix 1: remember a verified PIN for 10 min | 97 /s | 411 ms | 1,088 ms | CPU samples fell from 11,239 to 3,198, mostly test-user setup. Requests now waited **~370 ms for a database connection**: 10 pooled connections for 50 users, each payment holding one through its ML call. |
| Fix 2: pool 10 → 20, ML service 1 → 4 workers | **161 /s** | **213 ms** | 1,015 ms | Connection wait roughly halved; ML call ~40 ms. |

**Fix 1, the top bottleneck.** BCrypt is slow on purpose, and the PIN hash stays BCrypt (cost 10). What
changed is that after one successful BCrypt check, `PinService` remembers an HMAC-SHA256 of the PIN for 10
minutes. The HMAC key is random per process and the HMAC is bound to the stored PIN hash. Later payments in
that window are checked in microseconds. The security properties are unchanged:

- A wrong PIN never matches, so it still goes through BCrypt and counts towards the 3-attempt lockout.
- A locked account is refused before the cache is consulted.
- Changing the PIN changes the stored hash, so the remembered value stops matching.
- Nothing is persisted, and the values are useless without the in-memory key, which dies with the process.

This mainly helps bursts of payments (checkout, splitting a bill); a customer's first payment still pays for
one full BCrypt check. `PaymentAppTest.rememberedPinNeverLetsAWrongOrOldPinThroughOrSkipsTheLockout` covers it.

**Not changed on purpose.** The ML call runs inside the payer's row lock. Moving it out would shorten
connection hold times, but two simultaneous payments from one customer would then not see each other, and
the velocity rule could be dodged by sending payments in parallel.

## Next bottleneck (visible in Grafana)

Under sustained load the "payment pipeline" p95 climbs to ~800 ms while risk engine, ML and connection wait
stay under ~70 ms. That gap is time queued on **row locks of the few merchant accounts the benchmark pays**:
every payment to a merchant locks its account to post the credit. A real fix would credit hot accounts
through an append-only ledger and aggregate balances asynchronously, or shard merchant balances into
sub-accounts. That is a design change, not a tuning knob, and is listed in the roadmap.

ML timeouts: under 50-user load, 1–2% of ML calls exceeded the backend's 800 ms budget, and those payments
were scored by rules and behaviour only (the "ML fallback rate" panel). That is the designed degradation path,
not an error.

## Observability

`docker compose up` now also starts **Prometheus** (http://localhost:9090) and **Grafana**
(http://localhost:3000). Grafana opens the provisioned "SecurePay: payments and fraud" dashboard:
throughput, end-to-end latency percentiles, the latency of each stage, the risk-score distribution,
decisions per second, block rate (HOLD + DECLINE over all decisions), ML fallback rate and the database
connection pool.

![Grafana dashboard during the 20,000-payment run](../docs/screenshots/grafana-dashboard.png)

Metrics (from `/actuator/prometheus`, via Spring Boot Actuator and Micrometer):

| Metric | Meaning |
|---|---|
| `securepay_payment_duration_seconds` | payment pipeline time, by type and final status (histogram) |
| `securepay_risk_score` | final risk scores (buckets 10…100) |
| `securepay_risk_decisions_total{decision}` | APPROVE / VERIFY / HOLD / DECLINE counts |
| `securepay_risk_assessment_duration_seconds` | time inside the hybrid risk engine |
| `securepay_ml_duration_seconds{outcome}` | ML calls, `ok` or `unavailable` (fallback to rules) |
| `http_server_requests_seconds`, `hikaricp_*` | Spring's HTTP and connection-pool metrics |

On a public deployment set `METRICS_TOKEN`; `/actuator/prometheus` then needs
`Authorization: Bearer <token>`.

## Earlier results (H2 file database)

Before PostgreSQL, on the same laptop with H2 and one ML worker, 10 clients reached 43 payments/s (p50 232 ms).
That run is where the ML call (2,080 ms → 14 ms, IPv4 instead of `localhost`, single-threaded prediction) and
the PIN cost (BCrypt 12 → 10) were fixed.

## Caveats

- One laptop runs the database, backend, ML service, Prometheus and the load generator, so they compete for
  the same CPU. These numbers show the design holds up and where it bends, not production capacity.
- The benchmark pays a handful of merchants, which makes lock contention worse than a real spread of payees.

## Reproduce

```powershell
docker compose up --build -d          # or: .\scripts\start.ps1 with PostgreSQL configured
# Registration is rate limited to 20/minute per IP; the benchmark registers 50 test users:
#   set SECUREPAY_SECURITY_LOGINREQUESTSPERMINUTE=1000 on the backend for the run
python scripts\benchmark.py --payments 2000 --clients 50
```

Tuning knobs: `DB_POOL_SIZE` (default 20) and the ML service's `WEB_CONCURRENCY` (default 2 in Docker;
4 were used above).
