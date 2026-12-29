# API reference

Interactive docs: http://localhost:8080/swagger-ui.html (click **Authorize** and paste the JWT).

All endpoints are under `/api`. Send `Authorization: Bearer <token>` except for register/login.
Send `X-Device-Id: <random id kept by the client>` so device recognition works.
Money movements **require** `Idempotency-Key: <unique per operation>`; reuse it when retrying. The same key with
different contents gives 409. Every payment needs the payment PIN (428 when none is set yet).
Money-moving POSTs are limited to 30 per minute per customer (`PAYMENT_RATE_LIMIT`, 429 after that).

**Tokens:** login returns a 15-minute access token in the body and sets the refresh token as the cookie
`sp_refresh` (HttpOnly, SameSite=Strict, Path=/api/auth). `POST /auth/refresh` with header `X-SecurePay-Client: web`
returns a new access token and a new cookie; reusing an old refresh token ends the session.

Errors look like `{"status":400,"error":"Bad Request","message":"...","fieldErrors":{...}}`.

## Auth

| Method | Path | Notes |
|---|---|---|
| POST | `/auth/register` | `{fullName, email, password}` → `{token, expiresInSeconds, user}`; opens a savings account |
| POST | `/auth/login` | `{email, password}` → token; 401 for wrong credentials, an unknown email or a locked account |
| GET | `/auth/me` | Current user |
| POST | `/auth/refresh` | Cookie + `X-SecurePay-Client` header → new access token, rotated cookie |
| POST | `/auth/logout` | Ends this session and clears the cookie |
| GET | `/auth/sessions` | Active sessions: device, IP, created, last used, `current` |
| DELETE | `/auth/sessions/{id}` | Sign out one session |
| POST | `/auth/change-password` | `{currentPassword, newPassword}` |
| GET | `/auth/login-history` | Paged |
| GET | `/auth/devices` | Devices seen for this user |
| PATCH | `/auth/devices/{id}?trusted=true` | Trust / untrust a device |
| POST | `/auth/login/verify` | `{challenge, code}`: second step when 2-step is on. Login returns `twoFactorMethod` `EMAIL` (code emailed, or in `demoCode` when mail isn't configured) or `TOTP` (authenticator app; a recovery code also works) |
| GET | `/auth/totp` | `{enabled, recoveryCodesLeft}` |
| POST | `/auth/totp/setup` | `{secret, otpauthUri}` for the QR code; not active until confirmed |
| POST | `/auth/totp/enable` | `{code}` → `{recoveryCodes}` (8, shown once) |
| POST | `/auth/totp/disable` | `{password, code}` (code may be a recovery code) |
| POST | `/auth/login/passkey/options` | No auth. `{ceremony, publicKey}` for `navigator.credentials.get()` |
| POST | `/auth/login/passkey` | No auth. `{ceremony, credential}` → token, like `/auth/login`; no second step |
| GET | `/auth/passkeys` | My passkeys: label, created, last used |
| POST | `/auth/passkeys/options` | `{password}` → `{ceremony, publicKey}` for `navigator.credentials.create()` |
| POST | `/auth/passkeys` | `{ceremony, label, credential}` → the new passkey |
| DELETE | `/auth/passkeys/{id}` | Remove one |
| GET | `/public/config` | No auth. `{publicDemo, codesOnScreen, emailDelivery, nextResetAt, demoLogins}`; demo logins only on a public demo |

Every `/api` call is rate limited per client IP when `API_RATE_LIMIT` is set (429 with `Retry-After`), sign-in
and password-reset calls by `login-requests-per-minute`, and registrations by `REGISTRATION_RATE_LIMIT` per hour.

## Live updates

`GET /live` (any signed-in user) is an endless `text/event-stream`. Send the JWT in the `Authorization` header, so
read it with `fetch`, not `EventSource`.

| Event | Data | Meaning |
|---|---|---|
| `ready` | `{}` | Connected. After a reconnect, reload what is on screen. |
| `change` | `{"topic", "alert"}` | Something changed: `transactions`, `accounts`, `requests`, `alerts`, `tickets` or `cases` (admins only). Re-read it through the normal endpoints. `alert` is the customer's own new alert, otherwise `null`. |

A comment line every 20 seconds keeps the connection open. The stream ends when the token expires or is revoked.
At most 30 streams per IP address and 500 in total; beyond that the answer is 503.

## Accounts

| Method | Path | Notes |
|---|---|---|
| GET | `/accounts` | My accounts with balance, held and available |
| POST | `/accounts` | `{type: SAVINGS|CURRENT}` (max 5) |
| GET | `/accounts/{id}` | |
| POST | `/accounts/{id}/deposit` | `{amount, description?}` + Idempotency-Key |
| POST | `/accounts/{id}/withdraw` | Same; risk-scored like a transfer |
| POST | `/accounts/{id}/freeze` | Emergency lock (only an admin can unfreeze) |
| GET | `/accounts/{id}/statement?from=YYYY-MM-DD&to=YYYY-MM-DD&format=pdf\|csv` | Statement from the ledger: opening, running and closing balance |

## Card top-ups (Razorpay test mode)

| Method | Path | Notes |
|---|---|---|
| GET | `/topups/config` | `{cardTopUps, keyId, min, max, virtualDeposits}` |
| GET | `/topups` | My top-ups |
| POST | `/topups` | `{accountId, amount}` + Idempotency-Key → Razorpay order to open Checkout with |
| POST | `/topups/{id}/confirm` | `{razorpayOrderId, razorpayPaymentId, razorpaySignature}`; signature checked, payment fetched from Razorpay, credited once |
| POST | `/webhooks/razorpay` | No login; `X-Razorpay-Signature` over the raw body; events deduplicated |

## Transactions

| Method | Path | Notes |
|---|---|---|
| POST | `/transactions/transfer` | `{fromAccountId, toAccountNumber, amount, category?, description?}` |
| POST | `/transactions/{id}/verify` | `{otp}` for PENDING_VERIFICATION |
| GET | `/transactions` | My history, paged (`direction` is DEBIT/CREDIT from my point of view). Filters: `q` (name, reference, note), `direction`, `type`, `status`, `from`, `to` (dates), `min`, `max` (rupees) |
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

## Version 2 endpoints

| Method | Path | Notes |
|---|---|---|
| POST | `/auth/login/verify` | `{challenge, code}`: second step when 2FA is on (login returns `twoFactorRequired`) |
| POST | `/auth/forgot-password`, `/auth/reset-password` | Same answer for unknown emails; reset revokes all sessions |
| POST | `/auth/verify-email/resend`, `/auth/verify-email` | Email verification with a one-time code |
| PATCH | `/auth/profile` | `{fullName?, phone?, preferredLanguage?, twoFactorEnabled?}` |
| POST | `/auth/logout-all` | Ends every session on every device |
| GET / PUT | `/accounts/{id}/limits` | Customer limits; cannot exceed bank limits |
| GET | `/payments/merchants` | Verified billers (`UTILITIES`) and merchants |
| POST | `/payments/bill` | `{fromAccountId, billerAccountNumber, consumerNumber, amount}` + Idempotency-Key |
| POST | `/payments/merchant` | `{merchantAccountNumber, amount, cardId? or fromAccountId?, description?}` + Idempotency-Key |
| GET / POST / PATCH | `/cards`, `/cards/{id}` | Virtual cards: status, online/international switches, limit |
| GET / POST / PATCH | `/schedules`, `/schedules/{id}?status=` | Scheduled/recurring transfers (ONCE, DAILY, WEEKLY, MONTHLY) |
| POST | `/transactions/{id}/resend-otp` | New 5-minute code for a pending transaction |
| GET / PUT / DELETE | `/budgets` | Monthly category budgets with spend so far |
| GET / POST / DELETE | `/goals`, `/goals/{id}/contributions` | Savings goals |
| GET | `/analytics/monthly`, `/analytics/health` | 6-month flows and the financial health score |
| GET | `/support/faq` (public), POST `/support/assistant` | FAQ and rule-based assistant |
| GET / POST | `/support/tickets`, `/support/tickets/{id}/messages`, `/support/disputes` | Tickets; DISPUTE / UNAUTHORIZED_TRANSACTION open a fraud case |
| GET / POST | `/admin/cases`, `/admin/cases/{id}`, `/assign`, `/notes`, `/resolve`, `/close`, `/admin/cases/stats` | Fraud case management |
| GET / POST | `/admin/tickets`, `/admin/tickets/{id}/reply` | Support desk |
| POST | `/admin/transactions/{id}/reverse` | `{reason}`: refund via a REVERSAL transaction |
| GET | `/admin/reports/transactions?from&to` | CSV report |
| GET | `/admin/network?accountNumber&depth&days` | Fraud network graph and findings |
| GET | `/admin/ml`, `/admin/health`, `/admin/analysts` | ML monitoring, system health, analyst list |
| GET | `/admin/ml/training-data` | Reviewed payments as CSV for `train.py --feedback`: model inputs and `is_fraud`, no personal data |
| POST | `/admin/simulations/{scenario}` | NORMAL_SPENDING, LARGE_NEW_RECIPIENT, VELOCITY_BURST, ACCOUNT_TAKEOVER, ROUND_TRIPPING |

## Payment app (`/pay`)

Outgoing payments need the payment PIN: in the body for `/pay` endpoints, or the `X-Payment-Pin` header for the
classic endpoints (transfer, withdraw, bill, merchant) once a PIN is set. 3 wrong PINs lock payments for 30
minutes (HTTP 423); no PIN set gives HTTP 428.

| Method | Path | Notes |
|---|---|---|
| GET | `/pay/profile` | Pay ID, phone, PIN set?, receiving account, QR payload |
| PUT | `/pay/pin` | `{pin, password}`: set or change the PIN (rejects easy PINs) |
| PUT | `/pay/primary-account` | `{accountId}`: where money sent to your Pay ID lands |
| POST | `/pay/balance` | `{pin}`: balances, after the PIN |
| GET | `/pay/resolve?to=` | Pay ID, 10-digit mobile or account number → verified payee with `warningLevel` (NONE/CAUTION/DANGER) and `warnings` |
| POST | `/pay` | `{to, amount, note?, fromAccountId?, cardId?, pin}` + Idempotency-Key |
| GET / POST | `/pay/requests` | List incoming/outgoing; `{from, amount, note?}` creates a money request |
| POST | `/pay/requests/{id}/pay` | `{pin, fromAccountId?}` + Idempotency-Key (risk engine knows it is a request) |
| POST | `/pay/requests/{id}/decline`, `/cancel` | |
| GET | `/pay/contacts`, `/pay/contacts/{userId}` | Contacts, and the chat-style thread with one person |
| POST / DELETE | `/pay/contacts/{userId}/block` | Block or unblock |
| POST | `/pay/contacts/{userId}/report` | `{reason, details?}`: report a scammer (blocks, warns others, opens a case) |

## ML service (Python, port 8000)

| Method | Path | Notes |
|---|---|---|
| POST | `/predict` | Feature JSON (see `ml-service/training/features.py`) → `{fraud_probability, model_version, score, threshold, flagged, reasons}`; `reasons` are the top 3 TreeSHAP contributions pushing towards fraud |
| GET | `/health` | `{status, model_loaded}` |
| GET | `/model` | Version and evaluation metrics |
