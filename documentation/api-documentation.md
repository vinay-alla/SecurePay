# API reference

Interactive docs: http://localhost:8080/swagger-ui.html (click **Authorize** and paste the JWT).

All endpoints are under `/api`. Send `Authorization: Bearer <token>` except for register/login.
Send `X-Device-Id: <random id kept by the client>` so device recognition works.
Money movements **require** `Idempotency-Key: <unique per operation>`; reuse it when retrying.

Errors look like `{"status":400,"error":"Bad Request","message":"...","fieldErrors":{...}}`.

## Auth

| Method | Path | Notes |
|---|---|---|
| POST | `/auth/register` | `{fullName, email, password}` → `{token, expiresInSeconds, user}`; opens a savings account |
| POST | `/auth/login` | `{email, password}` → token; 401 wrong credentials, 423 locked |
| GET | `/auth/me` | Current user |
| POST | `/auth/change-password` | `{currentPassword, newPassword}` |
| GET | `/auth/login-history` | Paged |
| GET | `/auth/devices` | Devices seen for this user |
| PATCH | `/auth/devices/{id}?trusted=true` | Trust / untrust a device |

## Accounts

| Method | Path | Notes |
|---|---|---|
| GET | `/accounts` | My accounts with balance, held and available |
| POST | `/accounts` | `{type: SAVINGS|CURRENT}` (max 5) |
| GET | `/accounts/{id}` | |
| POST | `/accounts/{id}/deposit` | `{amount, description?}` + Idempotency-Key |
| POST | `/accounts/{id}/withdraw` | Same; risk-scored like a transfer |
| POST | `/accounts/{id}/freeze` | Emergency lock (only an admin can unfreeze) |
| GET | `/accounts/{id}/statement?from=YYYY-MM-DD&to=YYYY-MM-DD` | CSV download |

## Transactions

| Method | Path | Notes |
|---|---|---|
| POST | `/transactions/transfer` | `{fromAccountId, toAccountNumber, amount, category?, description?}` |
| POST | `/transactions/{id}/verify` | `{otp}` for PENDING_VERIFICATION |
| GET | `/transactions` | My history, paged (`direction` is DEBIT/CREDIT from my point of view) |
| GET | `/transactions/{id}` | Detail + risk assessment (sender only) + my ledger entries |

Money endpoints return a `TransactionResult`:

```json
{
  "transaction": {"id": 42, "reference": "TXN…", "status": "HELD", "amount": 40000.00, "riskScore": 60, "riskLevel": "HIGH", "...": "..."},
  "risk": {"ruleScore": 60, "mlProbability": null, "finalScore": 60, "level": "HIGH", "decision": "HOLD",
           "reasons": ["+25 Unusually large amount: ₹40,000.00 is 20.0x your recent average of ₹2,000.00", "+20 New recipient: …", "+15 Unrecognised device: …"]},
  "message": "Held for review by our fraud team…",
  "demoOtp": null,
  "replayed": false
}
```

Status codes: 200 for COMPLETED / PENDING_VERIFICATION / HELD / DECLINED and replays; 422 when a mandatory
check fails (status FAILED); 400 validation; 404 not found or not yours.

## Customer extras

| Method | Path |
|---|---|
| GET / POST | `/beneficiaries` (`{accountNumber, nickname}`) |
| DELETE | `/beneficiaries/{id}` |
| GET | `/alerts`, `/alerts/unread-count` |
| POST | `/alerts/{id}/read`, `/alerts/read-all` |
| GET | `/analytics/summary?days=30` |

## Admin (ROLE_ADMIN)

| Method | Path | Notes |
|---|---|---|
| GET | `/admin/stats` | Counts by status and risk level, customer balances |
| GET | `/admin/customers` | Paged, with accounts |
| PATCH | `/admin/accounts/{id}/status` | `{status: ACTIVE|FROZEN|CLOSED, reason}` |
| GET | `/admin/transactions?status=HELD` or `?riskLevel=HIGH` | Paged |
| GET | `/admin/transactions/{id}` | Full detail |
| POST | `/admin/transactions/{id}/review` | `{approve: true|false, note?}` for HELD transactions |
| GET | `/admin/alerts` | Warning/critical customer alerts feed |
| GET | `/admin/rules`, PATCH `/admin/rules/{id}` | `{points?, threshold?, enabled?}`; thresholds must stay ordered |
| GET | `/admin/audit-logs?action=LOGIN_FAILED` | Paged |
| GET | `/admin/reconciliation` | Ledger integrity check |

## ML service (Python, port 8000)

| Method | Path | Notes |
|---|---|---|
| POST | `/predict` | Feature JSON (see `ml-service/training/features.py`) → `{fraud_probability, model_version}` |
| GET | `/health` | `{status, model_loaded}` |
| GET | `/model` | Version and evaluation metrics |
