# HoneyChain Server (Spring Boot 3 / Java 21)

## 1. Database prerequisites
Re-run the full `HoneyChain_Final_Updated_Schema.sql` in the Supabase SQL Editor (it is idempotent).
Your pasted script only had the tables; the server needs the functions, indexes, triggers
and the `snapshot_json` columns that come after them.

The additive harvest-goal migrations are `database/20261129_harvest_goals_migration.sql`
(applied as `honeychain_harvest_goals`) and `database/20261129_harvest_goal_actor_index.sql`
(applied as `honeychain_harvest_goal_actor_index`). They create private goal/threshold
tables, cover their foreign keys, and add nullable goal provenance columns on
`harvest_sessions`; the existing harvest-session → harvest → batch SQL functions are unchanged.

The teaching simulation is a separate static web app in `harvest-simulation-web/`; it is not routed
from this API or from the React dashboard. Production dashboard KPIs exclude hives/apiaries explicitly
marked `[SAMPLE-DATA]`; sample rows remain available in ownership-scoped management lists with a badge.
Goal writes (insert, update, delete, and threshold notifications) execute through `JdbcClient.update()`,
not `query()`; `HarvestGoalIntegrationTest` proves the full upsert path against the real datasource and rolls back.

Then lock the tables away from Supabase's public REST API (this server connects as `postgres`, which bypasses RLS):

```sql
DO $$ DECLARE t text; BEGIN
  FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'public' LOOP
    EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', t);
  END LOOP;
END $$;
```

## 2. Configure
```bash
export DB_URL="jdbc:postgresql://aws-0-<region>.pooler.supabase.com:5432/postgres?sslmode=require"
export DB_USER="postgres.nuuvvnnwliixuuulzvdn"
export DB_PASSWORD="<database password>"
export SUPABASE_URL="https://nuuvvnnwliixuuulzvdn.supabase.co"
# Optional; defaults to the two local Vite origins when unset:
export CORS_ALLOWED_ORIGINS="http://localhost:5173,http://127.0.0.1:5173"
```
(Supabase dashboard -> Connect -> Session pooler.)

`application.yml` contains **no credentials**. It reads the four required variables above
and one optional `CORS_ALLOWED_ORIGINS`; it fails fast if any required value is missing.
Spring Boot reads environment variables natively;
`.env.example` is a placeholder-only template, not a file the app loads by itself.
Never commit `.env`.

**Windows (recommended):** copy `.env.example` to `.env`, fill in the four real values,
then run `.\run-local.ps1`. The script loads `.env` into the process and starts the
server; it prints only variable names, never their values.

**Manual / IDE:** export the variables in your shell before starting the app, or add
them to the IDE run configuration. In PowerShell:
`$env:DB_URL = "..."`, `$env:DB_USER = "..."`, `$env:DB_PASSWORD = "..."`,
`$env:SUPABASE_URL = "..."`. These last only for that terminal session.
Avoid `setx` for the password — it stores the value in the Windows registry.

**The password previously committed in `application.yml` must be rotated in the
Supabase dashboard.**

## 3. Run
```bash
mvn spring-boot:run
```

## 4. Register a device
```sql
-- token "my-secret-token" -> store only its SHA-256
UPDATE public.devices
SET device_token_hash = encode(digest('my-secret-token', 'sha256'), 'hex')
WHERE device_code = 'ESP32-001';
```

## 5. API
| Method | Path | Auth | Purpose |
|---|---|---|---|
| POST | /api/ingest/readings | X-Device-Token | sensor reading (also tracks door open/close) |
| POST | /api/ingest/health | X-Device-Token | battery / signal / uptime |
| POST | /api/harvest-sessions | Bearer JWT | start session |
| GET | /api/hives/{id}/harvest-goal | Bearer JWT | estimated accumulation, progress, 95%/100% notifications |
| PUT | /api/hives/{id}/harvest-goal | Bearer JWT | set/update target and baseline |
| POST | /api/hives/{id}/harvest-goal/reset-baseline | Bearer JWT | record a post-harvest baseline |
| POST | /api/hives/{id}/harvest-goal/start-harvest | Bearer JWT | start an owned session from a 95%+ goal |
| POST | /api/harvest-sessions/{id}/final-weight | Bearer JWT | estimate harvest |
| POST | /api/harvest-sessions/{id}/confirm | Bearer JWT | creates harvest + batch |
| POST | /api/harvest-sessions/{id}/reject | Bearer JWT | |
| POST | /api/harvest-sessions/{id}/cancel | Bearer JWT | |
| GET  | /api/harvest-sessions/{id} | Bearer JWT | session + audit events |
| POST | /api/batches/{id}/blockchain-records | Bearer JWT | hash snapshot, queue in outbox |
| GET  | /api/hives | Bearer JWT | owned hives with device + latest reading |
| GET  | /api/hives/summary | Bearer JWT | owned apiary/hive/device KPIs |
| GET  | /api/hives/{id} | Bearer JWT | single owned hive or 404 |
| GET  | /api/hives/{id}/telemetry?from=&to=&limit= | Bearer JWT | 10-min aggregates, raw fallback; ISO instants, default limit 1008, max 4320 |
| GET  | /api/hives/{id}/openings?limit=50 | Bearer JWT | hive opening history |
| GET  | /api/hives/{id}/latest | Bearer JWT | compatibility alias: latest reading + 24h aggregates |
| GET  | /api/notifications | Bearer JWT | ownership-scoped feed derived from hive health, device connectivity, batch proof status, and persisted harvest-goal threshold events (sample records excluded) |

Test:
```bash
curl -X POST localhost:8080/api/ingest/readings \
  -H "Content-Type: application/json" -H "X-Device-Token: my-secret-token" \
  -d '{"device_code":"ESP32-001","temperature":34.5,"humidity":62,"weight_kg":41.2,"door_open":false}'
```

## Not included
The blockchain outbox worker that signs and submits transactions (needs web3j and a private key kept
in a secret manager, never in the DB). It should poll `blockchain_outbox` with `FOR UPDATE SKIP LOCKED`.
