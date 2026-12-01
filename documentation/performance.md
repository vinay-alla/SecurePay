# Performance and integrity benchmark

Measured with [`scripts/benchmark.py`](../scripts/benchmark.py) against the full local stack (backend, ML
service and H2 file database on one machine). Every payment goes through the complete pipeline: JWT
authentication, payment-PIN check (BCrypt), limits, the rule engine and behavioural checks, a call to the ML
service, double-entry ledger posting with row locks, alerts and audit logging.

**Machine:** consumer laptop, AMD Ryzen (Zen 3+, family 25), Windows 10, everything running locally.
**Date:** December 2026.

## Results

| Scenario | Result |
|---|---|
| 1,000 payments, 10 concurrent clients | **43 payments/s**, latency p50 **232 ms**, p95 **289 ms**, p99 **328 ms**, **0 errors** |
| 200 payments, 1 client (no queueing) | latency p50 **82 ms**, p95 **106 ms** |
| 20 simultaneous payments of ₹100 from one account holding ₹1,000 | never overdrawn; 10 refused for insufficient funds, the rest completed or reserved; **every rupee accounted for** |
| Ledger reconciliation after all runs | **balanced**: total debits = total credits, 0 discrepancies |

Outcome mix: the benchmark deliberately fires payments faster than any person would, so after the first few
payments per customer the velocity rule escalates them to OTP verification (`PENDING_VERIFICATION`). That is
the fraud engine working: the payments are still fully processed and scored.

## What was optimised (and how it was found)

Profiling each endpoint separately showed where the time went:

| Step | Before | After | Fix |
|---|---|---|---|
| ML prediction call | 2,080 ms | 14 ms | `localhost` on Windows tried IPv6 first (~2 s stall) → use `127.0.0.1`; the Random Forest used every core per single-row prediction → serve on one thread |
| PIN verification | 216 ms | ~55 ms | BCrypt cost 12 → 10 for PINs (passwords keep 12). A PIN has at most 10⁶ values, so its real protection is the 3-attempt lockout; existing hashes are re-saved at the new cost on the next correct PIN |
| End-to-end, 10 clients | p50 414 ms, 24/s | p50 232 ms, 43/s | the two fixes above |

## Caveats

- Single machine, H2 file database and one ML worker; PostgreSQL and multiple workers would behave
  differently. These numbers show the design is sound, not production capacity.
- Remaining concurrent latency is mostly payments queueing on the same popular merchant accounts (pessimistic
  row locks) and BCrypt hashing on shared CPU cores. Both are deliberate trade-offs for correctness and security.

## Reproduce

```powershell
.\scripts\start.ps1 -NoBrowser
python scripts\benchmark.py --payments 1000 --clients 10
```
