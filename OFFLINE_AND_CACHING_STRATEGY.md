# Offline Handling & Caching Strategy

## 1. Problem

Two gaps were observed when the device had no network connection:

1. The app showed raw browser/network errors (e.g. `Failed to fetch`) instead of a clear "No internet connection" message.
2. There was no global indication that the device was offline, and no documented caching policy to keep behaviour predictable while online/offline.

## 2. Implemented offline UX

- **Global offline banner** (`client/src/components/common/OfflineBanner.tsx`)
  - Listens to `window` `online`/`offline` events.
  - Shows a fixed amber banner with a Retry action while `navigator.onLine === false`.
  - Mounted at the app root so it appears on every route (public and protected).
- **Typed API errors** (`client/src/lib/apiClient.ts`)
  - `ApiError` carries `kind: 'offline' | 'timeout' | 'network' | 'auth' | 'http'`.
  - Before any request, if the browser is offline the client immediately throws `ApiError(0, NO_INTERNET_MESSAGE, 'offline')` without issuing a fetch.
  - Fetch failures caused by a dead network map to `NO_INTERNET_MESSAGE` when offline, or a friendly `SERVER_UNREACHABLE_MESSAGE` when the browser is online but the backend cannot be reached.
  - Timeouts map to a clear timeout message.
- **Auth handling** (`client/src/contexts/AuthContext.tsx`)
  - Sign-in while offline shows `No internet connection. Check your network and try again.` instead of the raw Supabase/fetch error.
- **TanStack Query offline behaviour** (`client/src/lib/queryClient.ts`)
  - `networkMode: 'always'` for queries and mutations so TanStack Query does not silently pause requests while offline; the shared `apiClient` runs immediately and surfaces the friendly offline error.
  - Offline/auth/4xx errors are not retried; transient failures retry up to twice with exponential backoff.
  - Mutations are never queued offline and are not retried automatically.

## 3. Caching strategy

### Backend Redis cache (implemented)

`server/src/main/java/com/honeychain/cache/CacheService.java` provides a read-through cache
using `StringRedisTemplate` + Spring's `ObjectMapper` (JSON).

| Concern | Behaviour |
| --- | --- |
| Key layout | `hc:v1:{scope}:{generation}:{name}`; `scope` is the authenticated user's UUID or `public` for verification. |
| Scope generation | `hc:v1:gen:{scope}` increments on mutations; all entries for that scope are invalidated without scanning keys. |
| Ownership | User-scoped keys only; cached loaders still run the ownership-checked SQL on a miss. Cross-user data cannot share a key. |
| TTLs | Apiaries/hives detail 60s, hive list 15s, hive summary 10s, live readings/weight/goals 5s, telemetry 30s, openings/observations 60s, batches 30s, harvest session 5s, public verification 30s. |
| Failures | Any Redis error (connect/read/write) is caught; logs are throttled and the request falls back to PostgreSQL. `CACHE_ENABLED=false` disables caching entirely. |
| Configuration | `REDIS_URL` (default `redis://localhost:6379`) and `CACHE_ENABLED` (default `true`); timeouts are 800ms. |
| Deployment | `docker-compose.yml` includes a `redis:7-alpine` service (256 MB, LRU, no persistence) and wires `REDIS_URL=redis://redis:6379` into the backend. |
| Invalidation | Mutations bump the user scope (and `public` where relevant): apiaries, hives, harvest sessions/goals, blockchain records, device assignment/configuration, profile-independent ownership data. High-frequency telemetry relies on short TTLs (5s live, 15s list) rather than bumping every ingest. |

Cached read paths: `ApiaryService`, `HiveService` (list/get/summary/latest/telemetry/openings/observations/weight),
`BatchService`, `PublicVerificationService`, and harvest session reads; `HarvestGoalService.progress`.
The original constructors are kept for unit tests and delegate to a disabled cache.

### Backend Redis rate limiting (implemented)

`server/src/main/java/com/honeychain/ratelimit/RateLimitService.java` shares Redis with the cache but
uses a separate `hc:rl:v1:{sha256}` key space (rule + subject + window, never raw tokens or IDs).

| Concern | Behaviour |
| --- | --- |
| Distribution | Atomic Redis Lua `INCR` + `PEXPIRE` fixed-window counters; shared across backend replicas. |
| Subjects | Resolved client IP for public/provisioning/ingest ceiling; JWT subject for dashboard reads/mutations; authenticated device ID for ingest inside `IngestService`. |
| Proxy safety | Forwarding headers are honoured only from `RATE_LIMIT_TRUSTED_PROXIES`; the right-most untrusted `X-Forwarded-For` hop is used, with `X-Real-IP` as a trusted-proxy fallback. |
| Failures | Redis errors switch to a per-instance in-memory limiter and skip Redis for `RATE_LIMIT_REDIS_COOLDOWN_MS` (default 5s), then retry. Misconfigured non-positive limits fail closed. |
| Responses | `429` JSON error plus `Retry-After`, `RateLimit-Limit`, `RateLimit-Remaining`, `RateLimit-Reset`; allowed requests carry the `RateLimit-*` headers. |
| Configuration | `RATE_LIMIT_ENABLED`, `RATE_LIMIT_TRUSTED_PROXIES`, `RATE_LIMIT_WINDOW_SECONDS`, and the per-scope limits documented in `README.md` / `server/.env.example`. |

### Frontend TanStack Query cache (implemented)

`client/src/lib/queryClient.ts` + `client/src/lib/queryKeys.ts`:

| Concern | Behaviour |
| --- | --- |
| Query keys | Centralized in `queryKeys.ts`; hive queries share the `['hives']` prefix, batches share `['batches']`, verify/profile/provisioning have dedicated keys. |
| Freshness | Default `staleTime` 15s; per-query overrides (live hive/latest reading 5s, telemetry/batches/observations 30–60s, verification 15s). `gcTime` 5 minutes. |
| Deduplication | Identical in-flight queries share one request; `useHive` and `useLatestReading` share the raw hive query. |
| Invalidation | After successful mutations, hooks invalidate the affected query families (e.g. confirm harvest invalidates session, batches, and hives; recalibrate invalidates hives). |
| Sign-out | `queryClient.clear()` removes all cached server state on sign-out. |
| Offline | No persisted query cache: cached data lives only in memory for the tab and is not written to `localStorage`/`IndexedDB`. Failed requests are not cached as success. |
| Transport | `apiClient.ts` now only handles transport, auth, timeouts, typed errors, and offline detection (the old 5-second GET cache and prefix invalidation were removed). |

### Principles

1. **Never treat stale data as live.** TTLs are short, especially for live telemetry, weight, and public verification.
2. **Do not cache PII or secrets in persistent storage.** No API responses are written to `localStorage`/`IndexedDB`. Auth session storage is owned by Supabase.
3. **Public verification pages** show an explicit error when offline rather than a cached "verified" badge, because verification is a freshness-sensitive trust signal.
4. **Mutations are never queued offline.** Write actions fail fast with the offline message; replaying them later could duplicate harvest confirmations or device events.
5. **Cache is user-scoped at every layer.** Backend keys include the JWT subject; frontend clears all queries on sign-out.

## 4. Planned / next steps (not yet implemented)

1. **Offline read-only cache** using IndexedDB with explicit "last updated at" timestamps and a stale badge; fail closed for verification/blockchain status. Exclude auth and public verification data.
2. **Network status hook** shared by components (`useOnlineStatus`) to disable submit buttons and show inline offline messages near forms.
3. **Service worker** for app-shell caching so the UI can load offline and explain that live data is unavailable (no API caching by default).
4. **Additional Redis coverage** for remaining read-heavy endpoints (devices, alerts, telemetry aggregates) if profiling shows benefit, and per-entry invalidation if finer granularity is needed.

## 5. Verification

- Backend `mvn test`: 112 tests passing (includes Redis cache hit/invalidation/fallback, user-scope key isolation, rate-limit per-IP/user/device, proxy-spoofing, 429 headers, and Redis-failure fallback tests; integration tests use the disabled fallback or a live DB).
- Frontend `npm run lint`, `npm test` (query key tests), and `npm run build` pass.
- Playwright offline check: set browser context offline, navigate, confirm the offline banner and friendly no-internet message appear (no raw `Failed to fetch`).
