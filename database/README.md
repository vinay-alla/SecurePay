# Database

The schema lives with the backend so Flyway can apply it automatically on start-up:

- Migrations: [`backend/src/main/resources/db/migration`](../backend/src/main/resources/db/migration)
  (`V1__init.sql` creates every table and the default fraud rules).
- PostgreSQL-only migrations: [`backend/src/main/resources/db/vendor/postgresql`](../backend/src/main/resources/db/vendor/postgresql)
  (`V2__protect_audit_logs.sql` makes `audit_logs` append-only with a trigger).
- Seed data: [`DataSeeder.java`](../backend/src/main/java/com/securepay/config/DataSeeder.java) creates the system
  cash account, an admin, a demo customer and a few weeks of normal transactions (when `SECUREPAY_SEED=true`).

To add a change, create `V3__describe_change.sql` in the migration folder. Never edit a migration that has
already run against a shared database.

Design notes: [`documentation/database-design.md`](../documentation/database-design.md).
