# Honey Chain

Honey Chain is a smart beekeeping and honey supply-chain traceability platform. It combines hive telemetry, harvest management, honey batch traceability, QR verification, and optional blockchain anchoring.

This repository is a monorepo containing:

- **Frontend** (`client/`): React + TypeScript + Vite dashboard and consumer verification UI
- **Backend** (`server/`): Spring Boot 3 / Java 21 REST API
- **Database** (`database/`): PostgreSQL/Supabase migrations and seed data
- **Harvest simulation** (`harvest-simulation-web/`): standalone local-only teaching simulation
- **Docs** (`diagram and doc/`): architecture and provisioning documentation

## Tech stack

| Layer | Technology |
|---|---|
| Frontend | React 19, TypeScript, Vite, Tailwind CSS, Recharts, Supabase JS |
| Backend | Java 21, Spring Boot 3.3, Spring Security (JWT/OAuth2 resource server), JDBC |
| Database | PostgreSQL (Supabase) |
| IoT | ESP32 / ESP32-CAM JSON over HTTPS |
| Blockchain | Solidity on Polygon Amoy (optional verification layer) |
| Container | Docker, Docker Compose, nginx |
| CI/CD | GitHub Actions, GHCR |

## Repository structure

```text
.
├── client/                   # React frontend source
│   ├── src/
│   ├── Dockerfile
│   └── nginx.conf
├── server/                   # Spring Boot backend
├── database/                 # SQL migrations and seed data
├── harvest-simulation-web/   # Standalone local simulation
├── diagram and doc/          # Architecture diagrams and docs
├── .github/workflows/        # CI/CD pipeline
├── docker-compose.yml        # Container orchestration
├── Dockerfile                # Frontend container build
├── nginx.conf                # Frontend nginx config
├── DEPLOYMENT.md             # Deployment guide
└── .env.production.example   # Production env template
```

## Prerequisites

- Node.js 22+
- Java 21
- Maven 3.9+
- Docker + Docker Compose (for containerized deployment)
- A Supabase project (URL, anon key, DB password)

## Environment configuration

### Frontend (`.env`)

```bash
cp .env.example .env
```

```env
VITE_API_BASE_URL=http://localhost:8080
VITE_SUPABASE_URL=https://<project-ref>.supabase.co
VITE_SUPABASE_PUBLISHABLE_KEY=<publishable-anon-key>
```

### Backend (`server/.env`)

```bash
cd server
cp .env.example .env
```

```env
DB_URL=jdbc:postgresql://aws-0-<region>.pooler.supabase.com:5432/postgres?sslmode=require
DB_USER=postgres.<project-ref>
DB_PASSWORD=<database-password>
SUPABASE_URL=https://<project-ref>.supabase.co
CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173
REDIS_URL=redis://localhost:6379
CACHE_ENABLED=true
```

Redis is optional for local development: if `REDIS_URL` cannot be reached, the backend logs a throttled warning and reads directly from PostgreSQL. To run Redis locally with Docker: `docker compose up -d redis` (or any Redis 7 instance and set `REDIS_URL`).

### Rate limiting (Redis-backed)

`ApiRateLimitFilter` + `RateLimitService` enforce distributed fixed-window limits. Redis keys use an
atomic Lua increment/expire so limits are shared across backend replicas. If Redis is unavailable, a
per-instance in-memory limiter takes over immediately and Redis is retried after a short cooldown, so
the API fails safe instead of failing open.

| Scope | Default limit (per minute) | Config variable |
| --- | --- | --- |
| Public verification, per client IP | 120 | `RATE_LIMIT_PUBLIC_PER_IP` |
| Device provisioning, per client IP | 60 | `RATE_LIMIT_PROVISIONING_PER_IP` |
| Ingest ceiling, per client IP (NAT safe) | 6000 | `RATE_LIMIT_INGEST_PER_IP` |
| Ingest, per authenticated device | 60 | `RATE_LIMIT_INGEST_PER_DEVICE` |
| Dashboard reads, per JWT user | 600 | `RATE_LIMIT_READS_PER_USER` |
| Dashboard mutations, per JWT user | 120 | `RATE_LIMIT_MUTATIONS_PER_USER` |
| Sensitive mutations (confirm/reject/cancel, recalibration, harvest goal, device claim/token/delete, blockchain record), per JWT user | 30 | `RATE_LIMIT_SENSITIVE_MUTATIONS_PER_USER` |

Rejected requests return HTTP `429` with `{"error":"Too many requests. Please retry later."}` and
`Retry-After`, `RateLimit-Limit`, `RateLimit-Remaining`, `RateLimit-Reset` headers; allowed requests
also receive the three `RateLimit-*` headers. `X-Forwarded-For` is only read when the direct peer is
listed in `RATE_LIMIT_TRUSTED_PROXIES` (IPs or CIDR), and the right-most untrusted address is used so
clients cannot spoof the left-most entry. See `server/.env.example` for all variables.

**Production:** set `RATE_LIMIT_TRUSTED_PROXIES` to only your actual reverse-proxy/LB addresses, and
do not expose backend port `8080` directly to the internet (route traffic through nginx/TLS so the
forwarding headers are set by a trusted hop). `RATE_LIMIT_ENABLED=false` is intended only for local
debugging/tests.

Never commit `.env` files. Only `.env.example` and `.env.production.example` are tracked.

## Run locally

### Backend

```bash
cd server
./run-local.ps1   # Windows
# or
mvn spring-boot:run
```

Backend runs on `http://localhost:8080`.

### Frontend

```bash
cd client
npm install
npm run dev
```

Frontend runs on `http://localhost:5173`.

## Tests

### Backend

```bash
cd server
mvn test
```

Database smoke tests require Supabase credentials in environment variables.

### Frontend

```bash
cd client
npm run lint
npm run build
```

## Database

SQL migrations live in `database/`. Apply them through the Supabase SQL Editor or Supabase CLI in order. See `server/README.md` for migration details and RLS guidance.

## Docker deployment

```bash
cp .env.production.example .env
# Fill in real Supabase values
docker compose up -d --build
```

- Frontend: `http://localhost:3000` (or `FRONTEND_PORT`)
- Backend: `http://localhost:8080` (or `BACKEND_PORT`)
- Redis: `localhost:6379` (or `REDIS_PORT`); set `REDIS_URL` to use an external/managed Redis instead.
  Compose binds Redis and the backend to `127.0.0.1` only; expose them through the frontend nginx/TLS proxy.

The frontend nginx container proxies `/api/*` to the backend, so `VITE_API_BASE_URL` can be left empty for same-origin requests.

## CI/CD

GitHub Actions workflow: `.github/workflows/ci.yml`

- `backend`: Maven tests (excluding DB smoke test) + JAR packaging
- `backend-integration`: Supabase smoke tests when secrets are configured
- `frontend`: install, lint, type-check, build
- `docker`: on push to `main`/`master`, builds and pushes images to GHCR

Required GitHub Secrets:

- `DB_URL`, `DB_USER`, `DB_PASSWORD`, `SUPABASE_URL`
- `VITE_SUPABASE_URL`, `VITE_SUPABASE_PUBLISHABLE_KEY`

## In-dashboard ESP32 device simulator (local development)

In local development the dashboard includes **Monitoring → Device Simulator**
(`/device-simulator`), a browser replacement for running the device-side Postman
requests by hand.

1. Start the backend with `server/run-local.ps1` (sets `DEVICE_SIMULATOR_ENABLED=true` for that
   process only) and the frontend with `npm run dev`.
2. Open **Device Simulator**, click **Generate simulated device**, then **Bootstrap device**.
3. On the real **Hives** page, enter the physical PIN and assign the discovered sensor to an owned
   hive. The simulator's status poll captures the one-time device token and clears the setup token.
4. Send a heartbeat, health snapshot, and reading (or enable the 3s / 30s loops). The assigned hive
   detail and dashboard update from real API data.

The simulator calls the same provisioning and ingest endpoints as the ESP32. Its request log
redacts tokens, secrets, and the PIN. The helper endpoint
`POST /api/dev/simulator/factory-devices` requires an authenticated dashboard user and only exists
when `honeychain.device-simulator.enabled=true`; otherwise it returns `404`. Never enable it in
production. The page and sidebar entry are hidden from production builds unless
`VITE_ENABLE_DEVICE_SIMULATOR=true` is explicitly set.

The Postman collections in `diagram and doc/` remain available for manual/device testing.

## Harvest goal simulation

The interactive teaching simulation is deliberately **not** part of this React app. It lives in
`harvest-simulation-web/`, runs on port `5174`, and is labelled local-only:

```bash
cd harvest-simulation-web
npm install
npm start
```

This dashboard shows only live harvest-goal data or an explicit empty state; illustrative figures are not shown as hive data. Rows seeded with `[SAMPLE-DATA]` stay visible in management lists with a sample badge, but they are excluded from dashboard KPIs and the live harvest-goal card. The goal editor is available from the empty state, and harvesting stays disabled until live smoothed weight reaches 95% of the target.

## Production notes

- Rotate the database password that was previously committed in `application.yml`.
- Enable RLS on all public tables.
- Set `CORS_ALLOWED_ORIGINS` to your public frontend origin if calling the backend directly.
- Blockchain anchoring is optional and disabled by default. The database migration is
  `database/20261227_blockchain_anchoring_migration.sql`. Deploy `contracts/src/HoneyBatchRegistry.sol`
  to Polygon Amoy (see `contracts/README.md`), then set `HONEYCHAIN_BLOCKCHAIN_ENABLED=true`,
  `POLYGON_AMOY_RPC_URL`, `POLYGON_CONTRACT_ADDRESS`, and `POLYGON_SIGNER_PRIVATE_KEY` on the
  backend only. The worker claims outbox jobs with `FOR UPDATE SKIP LOCKED`, retries transient
  failures with backoff, waits for confirmations, and verifies the on-chain fingerprint before
  marking an anchor `confirmed`. Without a deployed contract the UI honestly reports
  "Not anchored" / "Queued for anchoring"; no transaction hash or verification is fabricated.
- Use a reverse proxy (nginx/traefik) with TLS in front of the containers. Do not publish the backend
  port publicly; keep `RATE_LIMIT_TRUSTED_PROXIES` restricted to the exact proxy addresses.
- Rate limiter tests cover per-IP, per-user, per-device, spoofed forwarding headers, Redis failure
  fallback, and window reset. Load-test concurrency targets before scaling out.

## License

This project is provided for development and educational use. Add a license file if you intend to distribute it.