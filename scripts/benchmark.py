"""
SecurePay load test. Measures payment throughput and latency through the FULL pipeline (JWT auth, PIN check,
limits, rule engine, behavioural checks, ML call when enabled, ledger posting, audit), then proves the
ledger is still consistent.

Usage (with the stack running):  python scripts/benchmark.py [--payments 1000] [--clients 10]
Start the backend with PAYMENT_RATE_LIMIT=0 and API_RATE_LIMIT=0 first: the normal per-customer limit
(30 payments a minute) would otherwise turn most benchmark payments into HTTP 429.
Admin credentials are read from backend/src/main/resources/application.yml (local test values).
Only the Python standard library is used.
"""
import argparse
import json
import platform
import re
import statistics
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

BASE = "http://localhost:8080/api"
ROOT = Path(__file__).resolve().parent.parent
YML = (ROOT / "backend/src/main/resources/application.yml").read_text(encoding="utf-8")
PASSWORD = "Bench@12345"
PIN = "8264"


def cfg(key):
    return re.search(rf"{key}: \$\{{[A-Z_]+:([^}}]+)\}}", YML).group(1)


def call(method, path, body=None, token=None, key=None, device="bench-device"):
    headers = {"Content-Type": "application/json", "X-Device-Id": device}
    if token:
        headers["Authorization"] = "Bearer " + token
    if key:
        headers["Idempotency-Key"] = key
    req = urllib.request.Request(BASE + path, method=method, headers=headers,
                                 data=json.dumps(body).encode() if body is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw or b"null")
        except ValueError:
            return e.code, raw.decode(errors="replace")


def make_customer(i, funds):
    email = f"bench-{i}-{uuid.uuid4().hex[:6]}@bench.local"
    status, reg = call("POST", "/auth/register", {"fullName": f"Bench User {i}", "email": email, "password": PASSWORD})
    if status != 201:
        raise SystemExit(f"Could not register a test customer ({status}): {reg}. Wait a minute (rate limit) and retry.")
    token = reg["token"]
    call("PUT", "/pay/pin", {"pin": PIN, "password": PASSWORD}, token=token)
    account = call("GET", "/accounts", token=token)[1][0]["id"]
    call("POST", f"/accounts/{account}/deposit", {"amount": funds}, token=token, key=str(uuid.uuid4()))
    return token


def percentile(values, p):
    ordered = sorted(values)
    k = max(0, min(len(ordered) - 1, round(p / 100 * (len(ordered) - 1))))
    return ordered[k]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--payments", type=int, default=1000)
    parser.add_argument("--clients", type=int, default=10)
    args = parser.parse_args()

    admin_token = call("POST", "/auth/login", {"email": cfg("admin-email"), "password": cfg("admin-password")})[1]["token"]
    health = call("GET", "/admin/health", token=admin_token)[1]
    print(f"Machine: {platform.processor() or platform.machine()} | {platform.system()} {platform.release()}")
    print(f"ML service: {health.get('mlService')} | database: {health.get('database')}\n")

    # ---------------------------------------------------------------- throughput
    print(f"Creating {args.clients} test customers...")
    tokens = [make_customer(i, 1_000_000) for i in range(args.clients)]
    merchant_list = [m["accountNumber"] for m in call("GET", "/payments/merchants", token=tokens[0])[1]]
    per_client = args.payments // args.clients
    latencies, outcomes = [], {}

    def run_client(idx):
        token = tokens[idx]
        local = []
        for n in range(per_client):
            to = merchant_list[(idx + n) % len(merchant_list)]
            t0 = time.perf_counter()
            s, r = call("POST", "/pay", {"to": to, "amount": 100 + (n % 50), "pin": PIN}, token=token,
                        key=str(uuid.uuid4()), device=f"bench-device-{idx}")
            local.append((time.perf_counter() - t0, s, r["transaction"]["status"] if isinstance(r, dict) and "transaction" in r else f"HTTP {s}"))
        return local

    print(f"Sending {per_client * args.clients} payments from {args.clients} concurrent clients...")
    start = time.perf_counter()
    with ThreadPoolExecutor(max_workers=args.clients) as pool:
        for result in pool.map(run_client, range(args.clients)):
            for latency, _, outcome in result:
                latencies.append(latency * 1000)
                outcomes[outcome] = outcomes.get(outcome, 0) + 1
    elapsed = time.perf_counter() - start
    total = len(latencies)
    errors = sum(v for k, v in outcomes.items() if k.startswith("HTTP"))

    print("\nThroughput test")
    print(f"  payments processed : {total} in {elapsed:.1f}s")
    print(f"  throughput         : {total / elapsed:.0f} payments/second")
    print(f"  latency p50/p95/p99: {statistics.median(latencies):.0f} / {percentile(latencies, 95):.0f} / {percentile(latencies, 99):.0f} ms")
    print(f"  outcomes           : {outcomes}")
    print(f"  server errors      : {errors}")

    # ---------------------------------------------------------------- contention: one account, many threads
    threads = 20
    hot = make_customer(999, 1000)  # 1,000 rupees; 20 x 100 attempted, so at most 10 can succeed
    hot_account = call("GET", "/accounts", token=hot)[1][0]["id"]
    target = merchant_list[0]

    def hammer(i):
        return call("POST", "/pay", {"to": target, "amount": 100, "pin": PIN}, token=hot, key=str(uuid.uuid4()),
                    device="bench-hot")

    with ThreadPoolExecutor(max_workers=threads) as pool:
        results = list(pool.map(hammer, range(threads)))
    statuses = {}
    for s, r in results:
        k = r["transaction"]["status"] if isinstance(r, dict) and "transaction" in r else f"HTTP {s}"
        statuses[k] = statuses.get(k, 0) + 1
    acc = next(a for a in call("GET", "/accounts", token=hot)[1] if a["id"] == hot_account)
    moved = sum(1 for s, r in results if isinstance(r, dict) and r.get("transaction", {}).get("status") == "COMPLETED") * 100
    print(f"\nContention test ({threads} simultaneous payments of 100 from one account holding 1,000)")
    print(f"  outcomes           : {statuses}")
    print(f"  final balance      : {acc['balance']} (held {acc['heldBalance']}); never negative: {float(acc['availableBalance']) >= 0}")
    print(f"  money accounted    : {1000 - float(acc['balance']) == moved}")

    # ---------------------------------------------------------------- ledger integrity
    rec = call("GET", "/admin/reconciliation", token=admin_token)[1]
    print("\nLedger reconciliation")
    print(f"  balanced           : {rec['balanced']}  (debits {rec['totalDebits']} = credits {rec['totalCredits']})")
    print(f"  problems           : {len(rec['problems'])}")


if __name__ == "__main__":
    main()
