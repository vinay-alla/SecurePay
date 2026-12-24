# Problem statement

Digital banking has made payments instant, and it has made fraud instant too. Banks face transaction fraud,
account takeover, identity misuse and suspicious fund movement, while customers expect payments to just work.

**Rule-only systems** catch known patterns but miss new ones and raise false alarms that interrupt honest
customers. **Pure ML systems** can find complex patterns but are black boxes, and a model must never be the
reason a frozen account manages to send money.

Customers also lack visibility into their own activity and risk, and analysts need one place to monitor
suspicious transactions, investigate them and keep an audit trail.

## Goal

Build **SecurePay**, a simulated digital banking platform that:

1. Performs banking operations reliably (accounts, deposits, withdrawals, transfers) with no lost or duplicated money.
2. Scores every outgoing transaction **before** it completes, combining rules, the customer's own behaviour and an ML model.
3. Explains every decision in plain language.
4. Responds in proportion to risk: approve, verify with an OTP, hold for review, or decline.
5. Gives analysts tools to review held payments, tune rules, freeze accounts and audit every action.
6. Keeps working (rules only) when the ML service is unavailable.

## Objectives and how the MVP meets them

| Objective | Implementation |
|---|---|
| Secure digital banking | JWT auth, BCrypt passwords, lockout, role-based access |
| Fraud detection | 15 rule and behaviour signals + optional ML (LightGBM) |
| Fraud prevention | OTP / hold / decline bands, funds reserved while pending |
| Explainable risk | Each signal is stored with its points and reason |
| Customer protection | Alerts for new devices, failed logins, held/declined payments; emergency freeze |
| Financial analytics | 30-day in/out, category breakdown, largest payment |
| Administrator monitoring | Stats, alert feed, review queue, customer management |
| Data integrity | Double-entry ledger, row locks, idempotency keys, reconciliation check |
| Accountability | Append-only audit log (database trigger on PostgreSQL) |
| Scalability | Stateless API, indexed queries, modular monolith that can be split later |

## Scope limits

Virtual funds only. Synthetic data for ML training. OTPs are emailed when mail is configured, or shown in the UI in
demo mode; there is no SMS. Not intended to process real financial transactions.
