# Moving the live database off Render's free plan

Render deletes free databases: ours stops accepting connections about **17 January 2027** (30 days after creation) and is
erased 14 days after that. Render shows the exact date on the `securepay-db` page. This page picks a replacement and lists the steps.
Nothing here has been done to the live database; the steps were rehearsed on throwaway containers (last section).

## Which host

Free plans as documented by each host on 23 December 2026:

| | Storage | Expires or sleeps | Singapore | From Render (IPv4) | Verdict |
|---|---|---|---|---|---|
| **[Neon](https://neon.com/docs/introduction/plans.md)** | 1 GB | No expiry stated. Sleeps after 5 idle minutes, wakes on the next query | [Yes](https://neon.com/docs/introduction/regions.md) | Yes | **Pick** |
| [Supabase](https://supabase.com/pricing.md) | 500 MB | Paused after 1 week without use; you must resume it by hand | Not checked | Only through its [session pooler](https://supabase.com/docs/guides/database/connecting-to-postgres.md); direct is IPv6 | Second choice |
| [Aiven](https://aiven.io/docs/products/postgresql/concepts/pg-free-tier) | 1 GB | May be powered off when idle; switched on by hand | Not guaranteed (Aiven may change the region) | Yes | Works, less predictable |
| [Render](https://render.com/docs/free) (again) | 1 GB | 30 days, then deleted. One free database at a time | Yes | Yes | Same problem every month |

Why Neon: it wakes up by itself, which suits a demo that is idle for days; it runs PostgreSQL 18, the version we use and
test; and it can be placed in Singapore, next to the app.

Limits to know about: 100 compute-hours a month (about 400 hours at the smallest size; the app sleeps after 15 idle
minutes, so the database does too) and 5 GB of traffic a month. Beyond those Neon suspends the database until the next month.

## Move

You need Docker Desktop running, and about 15 minutes. The commands are for PowerShell.

**1. Create the database.** Sign up at neon.com, create a project: PostgreSQL **18**, region **AWS Asia Pacific (Singapore)**, database
name `securepay`. Under *Connect*, turn **Connection pooling off** and copy the string. The host must not contain
`-pooler`: migrations need a direct connection.

**2. Choose: fresh start or copy.** The public demo is wiped and re-seeded every night anyway, so a fresh, empty database is
enough: skip to step 5 and the app creates and fills everything itself. To keep today's data, do steps 3 and 4.

**3. Stop the app and copy the data.** In Render, open the `securepay` service > Settings > *Suspend*, so no payment lands mid-copy.
Copy the *External Database URL* from `securepay-db`. Then, in an empty folder:

```powershell
$env:OLD_DB = Read-Host "Render external URL"
```
```powershell
$env:NEW_DB = Read-Host "Neon direct URL"
```
```powershell
docker run --rm -e OLD_DB -v "${PWD}:/dump" postgres:18-alpine sh -c 'pg_dump -Fc --no-owner --no-acl -d $OLD_DB -f /dump/securepay.dump'
```
```powershell
docker run --rm -e NEW_DB -v "${PWD}:/dump" postgres:18-alpine sh -c 'pg_restore --no-owner --no-acl --single-transaction --exit-on-error -d $NEW_DB /dump/securepay.dump'
```

The restore is one transaction: if anything fails, the new database is still empty and you can run it again.

**4. Check the copy.** Run this once with `OLD_DB` and once with `NEW_DB`; the results must be identical, and `total` must be 0
(every rupee a customer has is owed by the bank's cash account).

```powershell
"SELECT (SELECT count(*) FROM users) AS users, (SELECT count(*) FROM transactions) AS payments, (SELECT count(*) FROM ledger_entries) AS ledger, (SELECT sum(balance_paise) FROM accounts) AS total, (SELECT max(version::int) FROM flyway_schema_history) AS schema" | docker run --rm -i -e DB=$env:NEW_DB postgres:18-alpine sh -c 'psql -d $DB'
```

**5. Point the app at it.** Render > `securepay` > Environment > change `DATABASE_URL` to the Neon string and save. Do **not** change
`DATA_ENCRYPTION_KEY` or `JWT_SECRET`: phone numbers and authenticator secrets are encrypted with them. Resume the service if
you suspended it. Neon's `?sslmode=require&channel_binding=require` ending can stay; the app understands it.

**6. Keep the Blueprint from undoing it.** `render.yaml` still fills `DATABASE_URL` from `securepay-db`, and a Blueprint sync would put
the old value back. In the same sitting, commit this change: delete the whole `databases:` section and replace

```yaml
      - key: DATABASE_URL
        fromDatabase:
          name: securepay-db
          property: connectionString
```

with

```yaml
      - key: DATABASE_URL
        sync: false
```

**7. Check the app.** Wait for the deploy, then:

```powershell
node scripts/smoke-test.mjs https://securepay-d72d.onrender.com
```

Every line must say `ok`. Sign in as the demo customer, make one payment, and look at Admin > Overview. Leave `securepay-db`
alone until you are happy; it expires by itself. Delete `securepay.dump` afterwards: it holds the whole database.

## Roll back

The move only reads the old database, so going back is one setting, as long as Render has not expired it yet:

1. Render > `securepay` > Environment > set `DATABASE_URL` back to the *Internal Database URL* of `securepay-db`.
2. Revert the `render.yaml` change, if you made it.
3. Run the smoke test again.

Payments made on Neon in between stay on Neon. To bring them back as well, suspend the app and copy the other way before step 1. This
replaces everything in the old database:

```powershell
docker run --rm -e NEW_DB -v "${PWD}:/dump" postgres:18-alpine sh -c 'pg_dump -Fc --no-owner --no-acl -d $NEW_DB -f /dump/back.dump'
```
```powershell
docker run --rm -e OLD_DB -v "${PWD}:/dump" postgres:18-alpine sh -c 'pg_restore --clean --if-exists --no-owner --no-acl --single-transaction --exit-on-error -d $OLD_DB /dump/back.dump'
```

After 17 January there is no old database to return to. The way back is then a new empty database anywhere and step 5.

## What was tested, and what was not

- **Automatically, on every backend test run**: `HostedDatabaseTest` starts the app with only a Neon-style `DATABASE_URL`
  against PostgreSQL 18 with TLS and channel binding required and an ordinary, non-superuser login. All migrations run and the
  demo is seeded. Writing it uncovered three faults, now fixed: `channel_binding` was silently ignored, a `+` in a
  password became a space, and a Windows PC could not connect to some servers because of an outdated time-zone name.
- **By hand, 23 December 2026, on local containers**: these copy and rollback commands, typed in PowerShell as shown, from PostgreSQL 18 to a second PostgreSQL 18
  with TLS and a non-superuser owner. Row counts of every table, schema version, triggers and the total of all balances were
  identical in both directions, and the smoke test passed on the old database, the new one, and the old one again after
  rolling back with new payments included. Each copy took about 2 seconds.
- **Again on 24 December 2026, as a script**: old to new, then back with the new payments. A checksum of every row in all 32
  tables matched after each copy, and the smoke test passed on the old, the new and the restored old database.
- **Not tested**: a real Neon account (creating one is yours to do) and the clicks in Render's dashboard.
