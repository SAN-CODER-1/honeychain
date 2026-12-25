# Offline Handling & Client Caching Strategy

## 1. Problem

Two gaps were observed when the device had no network connection:

1. The app showed raw browser/network errors (e.g. `Failed to fetch`) instead of a clear "No internet connection" message.
2. There was no global indication that the device was offline, and no documented caching policy to keep behaviour predictable while online/offline.

## 2. Implemented now (offline UX)

- **Global offline banner** (`client/src/components/common/OfflineBanner.tsx`)
  - Listens to `window` `online`/`offline` events.
  - Shows a fixed amber banner with a Retry action while `navigator.onLine === false`.
  - Mounted at the app root so it appears on every route (public and protected).
- **Typed API errors** (`client/src/lib/apiClient.ts`)
  - `ApiError` now carries `kind: 'offline' | 'timeout' | 'network' | 'auth' | 'http'`.
  - Before any request, if the browser is offline the client immediately throws `ApiError(0, NO_INTERNET_MESSAGE, 'offline')` without hitting the cache or fetch.
  - Fetch failures caused by a dead network map to `NO_INTERNET_MESSAGE` when offline, or a friendly `SERVER_UNREACHABLE_MESSAGE` when the browser is online but the backend cannot be reached.
  - Timeouts map to a clear timeout message.
- **Auth handling** (`client/src/contexts/AuthContext.tsx`)
  - Sign-in while offline shows `No internet connection. Check your network and try again.` instead of the raw Supabase/fetch error.
- **No stale error caching**
  - Failed GET requests are removed from the in-memory cache immediately, so a retry after reconnecting is not stuck on a rejected promise.

## 3. Caching strategy

### Current layer (in-memory, per tab)

Implemented in `client/src/lib/apiClient.ts`:

| Concern | Behaviour |
| --- | --- |
| GET cache | 5-second TTL, keyed by path + sorted query params. |
| In-flight dedupe | Simultaneous identical GETs share one promise (prevents duplicate dashboard requests). |
| Mutation invalidation | Resource-prefix invalidation after successful `POST`/`PUT`/`DELETE`; harvest/batch mutations also invalidate `/api/hives`. Unknown non-API paths fall back to a full clear. |
| Error handling | Rejected GET promises are deleted from cache immediately. |
| Offline | Cache is not populated from failed requests; existing cached data is used only within its 5-second TTL. |

### Principles

1. **Never treat stale data as live.** TTL is intentionally short (5s). Outside that window the UI must show loading/error states, not silently keep fake freshness.
2. **Do not cache PII or secrets in persistent storage.** No API responses are written to `localStorage`/`IndexedDB`. Auth session storage is owned by Supabase.
3. **Public verification pages** should show an explicit error when offline rather than a cached "verified" badge, because verification is a freshness-sensitive trust signal.
4. **Mutations are never queued offline.** Write actions must fail fast with the offline message; replaying them later could duplicate harvest confirmations or device events.
5. **Visibility changes** are a good future trigger to invalidate and refetch (see next steps).

## 4. Planned / next steps (not yet implemented)

1. **React Query or equivalent** for per-resource cache keys, background refetch, retry/backoff, and optimistic update rollback.
2. **Offline read-only cache** using IndexedDB with explicit "last updated at" timestamps and a stale badge; fail closed for verification/blockchain status.
3. **Network status hook** shared by components (`useOnlineStatus`) to disable submit buttons and show inline offline messages near forms.
4. **Exponential backoff** for GET retries (e.g. 1s, 2s, 4s with jitter) for transient network failures, with no auto-retry for 4xx.
5. **Service worker** for app-shell caching so the UI can load offline and explain that live data is unavailable (no API caching by default).
6. **Frontend unit tests** for `ApiError` classification and cache invalidation behaviour (vitest is configured).

## 5. Verification

- `npm run lint` and `npm run build` pass.
- Playwright offline check: set browser context offline, navigate, confirm the offline banner and friendly no-internet message appear (no raw `Failed to fetch`).
