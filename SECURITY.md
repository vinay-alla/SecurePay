# Security

SecurePay is a learning and portfolio project. All money is virtual, and card top-ups run against Razorpay's
**test mode only**: the backend refuses to start with a live key. Please do not test against the public demo
with automated scanners; run the project locally instead (see [PROJECT_STATUS.md](PROJECT_STATUS.md)).

To report a problem, open a GitHub issue without exploit details, or use GitHub's private vulnerability reporting
on the repository.

This file lists every security measure, where it lives in the code, how it is tested, and an OWASP Top 10 (2021)
self-audit with the risks that remain.

## 1. Measures

### Passwords, PINs and one-time codes

| Measure | Details | Code |
|---|---|---|
| Password hashing | BCrypt, cost 12. Policy: 8+ characters with upper and lower case, a number and a symbol, enforced on the server. | `AppConfig`, `AuthDtos` |
| Account lockout | 5 wrong passwords lock the account for 15 minutes. A warning alert goes to the owner after 3. The counter is updated under a row lock, so parallel guesses cannot all slip through before the lock. | `PasswordGuard` |
| Same lockout for every password check | Changing the password, turning off 2FA and setting a PIN all count wrong passwords toward the same lockout. If a lockout happens there, every session is signed out. | `PasswordGuard.matches` |
| No user enumeration at sign-in | An unknown email still runs a BCrypt comparison against a dummy hash, so both answers take the same time. A locked account gives the same answer, in the same time, as an unknown email; its owner gets an alert. "Account disabled" is only revealed after the correct password. | `AuthService.login` |
| Payment PIN | 4–6 digits, BCrypt cost 10. **Required for every payment** (no PIN set → HTTP 428). 3 wrong tries lock payments for 30 minutes, checked under a row lock. | `PinService` |
| One-time codes | 6 digits, stored only as SHA-256 hashes, compared in constant time, 5 minutes, 3 attempts, at most 3 resends per payment (a resend does not give new guesses). Never logged. | `CodeService`, `TransactionService` |
| Password reset | The reset code is emailed. In demo mode it is shown on screen **only to a device the account already trusts**, never to an anonymous visitor. The response is the same whether or not the email exists. | `AuthService.forgotPassword` |
| Two-factor sign-in (TOTP) | RFC 6238 authenticator apps, ±1 step window, each code usable once, 8 single-use recovery codes (stored as SHA-256 hashes). Turning it off needs the password. The secret is encrypted at rest. | `TotpService` |

| Passkeys (WebAuthn) | The device must check the person (fingerprint, face or PIN), so a passkey counts as two factors and no code follows. Bound to the site's address, so a lookalike site cannot use it. Challenges are stored on the server, work once and last 5 minutes. Adding one needs the password and raises an alert. Only public keys are stored. | `PasskeyService` |

### Sessions and tokens

| Measure | Details | Code |
|---|---|---|
| Short access token | JWT (HS256), 15 minutes, carries the user id, role and a session id (no email). Kept **in memory only** in the browser, never in `localStorage`. | `JwtService`, `frontend/src/services/api.js` |
| Rotating refresh token | `selector.secret` in an `HttpOnly; SameSite=Strict; Path=/api/auth` cookie (`Secure` on HTTPS). Only its SHA-256 is stored. Every use replaces it. Idle timeout 7 days, absolute limit 30 days. | `SessionService`, `AuthController` |
| Stolen-token detection | Reusing an old refresh token (after a 20 s grace for two tabs refreshing at once) ends that session at once, sends a critical alert `SESSION_COPIED` and writes `REFRESH_TOKEN_REUSED` to the audit log. | `SessionService.renew` |
| Server-side session check | Every request checks that its session is still active, so signing out, "sign out everywhere", a password change or reset, or an admin disabling the user takes effect on the next request, including open live-update streams. | `TokenVerifier`, `LiveChangeListener` |
| Active sessions page | Customers see each signed-in browser (device, IP, last use) and can end any of them. | `GET/DELETE /api/auth/sessions` |
| Cross-tab refresh | Tabs share one refresh through `navigator.locks`, so they never race each other into a false "token reused" alarm. | `api.js` |
| Startup checks | Outside the `dev` profile the app refuses to start with a published or placeholder JWT secret. It refuses a non-`rzp_test_` Razorpay key everywhere. It refuses the default admin password unless the app runs as the public demo. | `StartupChecks` |

### Requests

| Measure | Details | Code |
|---|---|---|
| Input validation | Bean Validation on every request body and on query parameters (paging limits, `@Size`, `@Pattern`, `@PositiveOrZero`, ISO dates). Bad input gives HTTP 400 with field errors, never a 500. | `*Dtos`, controllers, `GlobalExceptionHandler` |
| Parameterized queries | Spring Data JPA and the JPA Criteria API only, never SQL built from strings. Search text is bound as a parameter, and `%`/`_` are escaped. | `TransactionSearch` |
| Rate limits | Shared through Redis when `REDIS_URL` is set; otherwise, or while Redis does not answer, counted per server. Per IP: 600 API calls/minute, 20 logins/minute, registrations per hour (configurable). Per customer: 30 money-moving requests/minute (`PAYMENT_RATE_LIMIT`). | `RateLimitFilter`, `PaymentRateLimitFilter` |
| CORS | Only the origins in `CORS_ORIGINS`. In production the app and API share one origin, so no cross-origin access is needed. | `SecurityConfig` |
| CSRF | The API uses `Authorization: Bearer`, which browsers never attach on their own. The two endpoints that use the cookie (`/api/auth/refresh`, `/api/auth/logout`) also require a custom `X-SecurePay-Client` header (which forces a CORS preflight) and a matching `Origin`, on top of `SameSite=Strict`. | `AuthController` |
| Secure headers | `Content-Security-Policy` (`default-src 'self'`, `object-src 'none'`, `frame-ancestors 'none'`; Razorpay's hosts only when card top-ups are on), HSTS on HTTPS, `X-Content-Type-Options`, `X-Frame-Options: SAMEORIGIN` (the CSP's `frame-ancestors 'none'` is the stricter rule browsers apply), `Referrer-Policy: same-origin`, `Permissions-Policy`, `Cross-Origin-Opener-Policy`. The nginx image sends the same. | `SecurityHeaders`, `frontend/nginx.conf` |
| Errors | One error format, no stack traces or SQL in responses. Unexpected errors are logged on the server only. | `GlobalExceptionHandler` |
| Idempotency | Every money-moving endpoint takes an `Idempotency-Key`. The same key with the same request returns the first result. The same key with a different request gives 409. The browser adds keys by itself and keeps them across retries. | `TransactionService`, `api.js` |

### Data

| Measure | Details | Code |
|---|---|---|
| Ownership checks | Every account, transaction, card, request and ticket lookup checks the owner. Someone else's id gives 404, not 403. | services |
| Least disclosure | A payment's recipient sees only completed and reversed payments, without the sender's risk score, failure reason or who initiated it. | `TransactionDtos.forCustomer`, `TransactionSearch` |
| Encryption at rest | Phone numbers and TOTP secrets: AES-256-GCM with a key id prefix (`enc:<id>:...`), key from `DATA_ENCRYPTION_KEY`, with `DATA_ENCRYPTION_PREVIOUS_KEY` for rotation. Phone lookups use an HMAC instead of the plain number. Old rows are re-encrypted at startup. | `FieldCipher`, `EncryptedText`, `FieldEncryptionUpgrade` |
| Money in whole paise | Every amount is a `BIGINT` count of paise. No floating point anywhere money is stored or added. | `V7__money_as_paise.sql`, `Money` |
| Database guards (PostgreSQL) | `CHECK` keeps balances from going negative. Triggers make the ledger and audit log append-only, check at commit that each balance equals its newest ledger entry, and block `TRUNCATE`. | `V7`, `V8__ledger_guards.sql` |
| Statements | CSV cells that start with `= + - @` are prefixed so spreadsheets do not run them as formulas. Downloads are `Cache-Control: no-store`. | `StatementService` |

### Payments by card (Razorpay test mode)

| Measure | Details |
|---|---|
| Test mode only | The key id must start with `rzp_test_` or the app does not start. Card top-ups stay off until the keys are set. |
| Amount set by the server | The browser sends an amount, the server creates the Razorpay order (₹1 to ₹1,00,000). The browser cannot change what is charged. |
| Two signature checks | Checkout result: HMAC-SHA256 of `order_id|payment_id` with the key secret. Webhook: HMAC-SHA256 of the raw body with the webhook secret. Both compared in constant time. A failed check is audited and never credits. |
| Ask Razorpay, not the browser | Before crediting, the server fetches the payment from Razorpay's API and checks order, amount, currency and status. It captures it if needed. |
| Exactly once | The top-up row is locked, a paid top-up is never credited again, and webhook events are recorded by event id. Tested with 8 threads racing the checkout callback against the webhook. |

### Audit and alerts

- Every sensitive action goes into `audit_logs` with actor, target, details, **IP address** and time: sign-in success and
  failure, lockouts, refresh-token reuse, password, PIN and 2FA changes, sessions ended, payments, reversals, admin
  decisions, top-ups and bad signatures, statement downloads.
- The audit log is written in the same database transaction as the action, mapped `@Immutable`, and protected on
  PostgreSQL by triggers that reject `UPDATE`, `DELETE` and `TRUNCATE`.
- Customers get an alert for every payment in and out, new-device sign-ins, failed sign-ins, lockouts, password and
  2FA changes, passkeys added or removed, and copied sessions, live in the browser and in the notifications list. Warnings and
  critical alerts are also emailed when mail is configured, to verified addresses only, with an hourly limit per address.

## 2. How it is tested

| Test class | What it proves |
|---|---|
| `MoneySafetyTest` (H2), `PostgresMoneySafetyTest` (PostgreSQL 18) | Concurrent transfers never overdraw or double-pay. Idempotency under races. Parallel wrong PINs and passwords cannot bypass the lockouts. The database rejects negative balances and ledger edits. |
| `SessionSecurityTest` | Cookie flags. Rotation, grace window and reuse detection. CSRF header and Origin checks. Listing and ending sessions. Security headers. Recipients cannot see failed payments. Filter validation. |
| `RazorpayTopUpTest` | Credits exactly once across checkout, webhook and repeats. Forged signatures and wrong amounts never credit. Webhook-only credit. A concurrent race. |
| `PaymentAppTest`, `FeatureTest`, `TransactionFlowTest`, `PublicDemoTest` | PIN required on every payment. Reset codes not shown to strangers. Ownership checks. Demo accounts protected. |
| `PasskeyTest` | Sign-in with a passkey. Refused: replayed or expired challenges, another site's address, an unverified person, a foreign key, a removed passkey, disabled users. Password needed to add one. |
| `SecurityApiTest` | A locked account cannot be told apart from an unknown email, by answer or by work done. |
| `AlertEmailTest` | Warnings are emailed after commit only, never to unverified addresses, within their own limit. |
| `RedisTwoInstancesTest`, `JobLockTest` | Two servers share limits, live updates and session ends; a hanging Redis does not stop them; timed jobs run once. |
| `scripts/smoke-test.mjs` (CI, against the Docker image) | CSP present. Refresh token only in an HttpOnly, SameSite=Strict cookie. Unauthenticated calls rejected. |

GitHub Actions also runs CodeQL, Dependabot, `npm audit` and the full test suites on every pull request.

## 3. OWASP Top 10 (2021) self-audit

| # | Risk | How SecurePay handles it | What remains |
|---|---|---|---|
| A01 | Broken access control | Role checks on `/api/admin/**`. Owner checks on every lookup (404 for others' data). Recipients see a reduced view. Sessions checked on the server on every request. Shared demo accounts cannot change their password, 2FA or sessions. | `GET /api/accounts` shows balances without the PIN, a deliberate convenience. |
| A02 | Cryptographic failures | BCrypt for passwords and PINs. SHA-256 for codes and refresh tokens. AES-256-GCM for phone numbers and TOTP secrets. HSTS. Secrets only from the environment, and published defaults refused outside dev. | Email addresses are stored in plain text because they are the login key. If `DATA_ENCRYPTION_KEY` is not set, the key is derived from the JWT secret (a startup warning says so). |
| A03 | Injection | JPA and Criteria API with bound parameters. LIKE wildcards escaped. CSV formula guard. React escapes all output, and CSP blocks inline scripts. | None known. |
| A04 | Insecure design | Double-entry ledger with database-enforced invariants. Idempotency keys. Row locks in a fixed order. Risk engine before every payment. Server-side amounts for card payments. Threats are written down in this file. | No formal threat-model document beyond this file. |
| A05 | Security misconfiguration | Startup checks for secrets and live keys. Secure headers. Local-only ports in Docker Compose. Swagger can be turned off (`API_DOCS_ENABLED=false`). Errors without internals. | The public demo keeps the OpenAPI docs on, on purpose. The Vite dev server (port 5173) listens on all interfaces when run with Docker Compose. |
| A06 | Vulnerable and outdated components | Dependabot for Maven, npm, pip, Docker and Actions. `npm audit` in CI. Current Spring Boot, React and PostgreSQL releases. | Two open advisories have no fixed release yet (checked 26 December 2026). `jjwt` up to 0.13.0 inflates encrypted tokens without a limit: not reachable, because we hold no decryption key and refuse such tokens first (`JwtServiceTest`). `lightgbm` up to 4.7.0 trusts crafted model files: we only load the model we trained ourselves. Update both when a fix appears. |
| A07 | Identification and authentication failures | Password policy, lockout, timing-safe login, passkeys, TOTP with recovery codes, rotating refresh tokens with reuse detection, new-device alerts, sessions page. | Registration shows whether an email is taken. Changing the password does not remove passkeys; they are listed on the Security page and every new one is announced. Demo mode shows one-time codes on screen. |
| A08 | Software and data integrity failures | Razorpay signatures checked on the raw body, payments confirmed with Razorpay's API, webhook events deduplicated. Append-only ledger and audit log. Flyway checksums. CI builds images from source. | Container images are not signed. |
| A09 | Security logging and monitoring failures | Audit log with IP for every sensitive action, immune to edits on PostgreSQL. Customer alerts. Prometheus metrics and Grafana dashboard. Admin audit-log page. | No external log shipping or alerting rules out of the box. |
| A10 | Server-side request forgery | The backend calls only fixed URLs from configuration (ML service, Razorpay API, email API). No endpoint fetches a user-supplied URL. | None known. |

## 4. Known limitations

- Running several servers needs `REDIS_URL`; without it each one counts rate limits by itself and live updates reach only
  browsers connected to the same server. Alert texts pass through Redis, so keep it private or use `rediss://`.
- The public demo shares logins, shows one-time codes on screen and resets every day. It is a demo, not a bank.
- Card top-ups are test mode only. There is no KYC, no real payout path and no PCI scope: card details are
  entered only in Razorpay's own window, never on SecurePay's pages.
