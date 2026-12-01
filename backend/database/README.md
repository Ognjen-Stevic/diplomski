# Database schema reference

`schema.sql` is a schema-only snapshot of the authoritative PostgreSQL database. It contains no business rows and remains an explicit tool for creating a new empty database. Spring's basic `schema.sql` initialization stays disabled.

Versioned runtime changes are managed by Flyway. Maven packages the managed migrations through `V012` into `classpath:db/migration`; Spring Boot validates and applies them before Hibernate and every bean marked with `@DependsOnDatabaseInitialization`. The unrelated legacy V008 data correction remains explicitly excluded as described below.

For databases that used the former manual AI process, startup reads the transactional `ai_schema_migration` ledger once and creates a matching Flyway baseline. A missing or non-contiguous ledger fails startup rather than guessing. Once `flyway_schema_history` exists, it is the authoritative migration ledger.

`V008__replace_product_placeholder_with_jpg.sql` is a legacy product-data correction and is intentionally excluded from automatic AI startup migration. It must not be mixed into an AI recovery startup because it updates unrelated business rows.

The existing database remains the source of truth. Creating or restoring an empty database is an explicit operator action and must never target an existing environment.

## Create an empty database in the future

1. Back up and verify the source environment using the organization's normal backup process.
2. Create a new, empty PostgreSQL database.
3. Apply the reference only to that empty database:

   ```text
   psql --set ON_ERROR_STOP=1 --host <host> --username <user> --dbname <new-empty-database> --file database/schema.sql
   ```

4. Configure the application through environment variables and start it. Flyway applies pending versioned migrations first; Hibernate then validates entity mappings.
5. Run backend integration tests and API smoke tests before importing any approved business data.

Do not execute Flyway-managed scripts manually. Add every future runtime schema change as a new immutable versioned migration, verify it against an isolated PostgreSQL database, and let application startup apply it. Never edit a version that already appears in `flyway_schema_history`.
