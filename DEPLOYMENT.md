# Honey Chain v1 - Deployment Guide

## Architecture
- **Frontend**: React + Vite, served by nginx (SPA + `/api` proxy to backend).
- **Backend**: Spring Boot 3 / Java 21 (JAR in Docker).
- **Database**: Hosted Supabase (PostgreSQL). Migrations already applied.

## Prerequisites
- Docker + Docker Compose
- A Supabase project (URL, anon key, DB password)

## 1. Configure environment
```bash
cp .env.production.example .env
# Edit .env with real Supabase values
```

Required values:
- `DB_URL`, `DB_USER`, `DB_PASSWORD`, `SUPABASE_URL`
- `VITE_SUPABASE_URL`, `VITE_SUPABASE_PUBLISHABLE_KEY`

Leave `VITE_API_BASE_URL` empty so the frontend uses the nginx same-origin proxy.

## 2. Build and run
```bash
docker compose up -d --build
```

- Frontend: http://localhost:${FRONTEND_PORT:-3000}
- Backend:  http://localhost:${BACKEND_PORT:-8080}

## 3. Local development (without Docker)
Backend:
```bash
cd server
cp .env.example .env  # fill values
./run-local.ps1       # Windows
# or: mvn spring-boot:run (with env vars exported)
```

Frontend:
```bash
cd honeychain
cp .env.example .env  # fill values
npm install
npm run dev
```

## 4. Production notes
- Set `CORS_ALLOWED_ORIGINS` to your public frontend origin if calling the backend directly.
- Rotate the database password that was previously committed in `application.yml`.
- Enable RLS on all public tables (see server README).
- Blockchain anchoring: apply `database/20261227_blockchain_anchoring_migration.sql`, deploy
  `contracts/src/HoneyBatchRegistry.sol` to Polygon Amoy (`cd contracts && npm install && npm run deploy:amoy`),
  then enable the included outbox worker with `HONEYCHAIN_BLOCKCHAIN_ENABLED=true` and the
  `POLYGON_*` variables. It stays disabled by default and never runs with a missing contract/signer.
- Use a reverse proxy (nginx/traefik) with TLS in front of the containers.
## CI/CD (GitHub Actions)
Workflow: .github/workflows/ci.yml
- ackend: runs Maven tests (excluding DB smoke test) + packages JAR.n- ackend-integration: runs Supabase smoke tests when secrets are configured.n- rontend: installs, lints, type-checks, builds.n- docker: on push to main/master, builds and pushes images to GHCR: ghcr.io/<owner>/honeychain-backend, ghcr.io/<owner>/honeychain-frontend.n
Required GitHub Secrets:n- DB_URL, DB_USER, DB_PASSWORD, SUPABASE_URL (for integration tests)n- VITE_SUPABASE_URL, VITE_SUPABASE_PUBLISHABLE_KEY (for frontend build / images)
