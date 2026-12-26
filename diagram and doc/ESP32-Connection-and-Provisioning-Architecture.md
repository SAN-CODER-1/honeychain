# Honey Chain — ESP32 Connection &amp; Provisioning Architecture

**Date:** 2026-11-29  
**Scope:** Backend contract, database schema, dashboard flow, and operational procedure for connecting an ESP32 sensor to a farmer-owned hive. Firmware source is **not** in this repository; no firmware is claimed to be implemented, flashed, or field-tested here.

Companion files:

- `ESP32-Connection-Provisioning-Sequence.mmd` — end-to-end message sequence
- `ESP32-Provisioning-State-Machine.mmd` — lifecycle states
- `Honey-Chain-End-to-End-Architecture.mmd` — whole-system view
- `Device-Provisioning-API-Contract.md` — exact request/response shapes

## 1. Outcome

A farmer creates an apiary and hive, powers on a factory-provisioned sensor,
sees **New sensor discovered — Sensor HC-002 — Ready** in the dashboard, enters
the 6-digit physical PIN printed on the sensor enclosure, chooses one of their
own hives, and the sensor becomes usable only after its **first successful
reading**.

The farmer interface never displays pairing session IDs, UUIDs, token hashes,
raw credentials, or API endpoints.

## 2. Trust anchor and secret handling

An arbitrary device cannot register itself. `public.device_factory_registry`
must already contain the `device_uid` and the **SHA-256 hash** of a one-time
activation secret. The device proves possession of that secret in the
bootstrap call. Only the backend, using its configured database credentials,
can read these tables; they are not granted to Supabase `anon` or
`authenticated` roles.

| Value | Persistence | Delivery |
|---|---|---|
| Factory activation secret | Hash only | Out-of-band at manufacture; sent by device once |
| Physical PIN (6 digits) | bcrypt hash only in `device_factory_registry.physical_pin_hash` | Printed on the device enclosure; entered by the farmer in the dashboard |
| Setup token | Hash only | Bootstrap response; invalidated after device token delivery |
| Device token | Hash only (`SHA-256`, lowercase hex) | Once via device status poll or rotation exchange |

`DeviceAuthService` compares hashes with `MessageDigest.isEqual` (constant
time) and rejects revoked devices. Tokens are 32 random bytes encoded as
base64url; PINs are hashed with bcrypt because a 6-digit keyspace is too small
for fast unsalted hashing.

## 3. Lifecycle

`device_factory_registry` and `devices.provisioning_status` are advanced in
the same transaction:

```
factory_new → discovered → pin_verified → assigned → provisioned → active → revoked
                  ↓             ↓             ↓           ↓
               expired       expired       revoked     revoked
```

- Discovery window: **10 minutes**; a claimed session that is not provisioned
  within **24 hours** also expires.
- PIN verification is bound to the authenticated farmer and expires after
  **5 minutes**. The 6-digit PIN is compared against its bcrypt hash.
- Failed PIN attempts are persisted on the factory registry; **5** consecutive
  failures lock the device for **15 minutes**, and the lock survives new
  bootstrap sessions. A successful claim consumes the PIN
  (`pin_consumed_at`).
- Claim requires a `pin_verified` session completed by the same JWT subject and
  a hive owned by that subject (`apiaries.created_by`).
- Claim creates **exactly one** `devices` row in `assigned` state.
- Status poll generates the device token, stores only its hash, clears the
  setup-token hash, and returns the token **once**.
- The first authenticated telemetry reading activates the device and session.
- Rotation is queued by the farmer and delivered on the next device poll.
- Revocation clears the device token hash and revokes all credential rows.

Existing devices were backfilled with `provisioning_status = 'active'` by the
migration so current telemetry keeps working unchanged.

## 4. Data model

Applied migrations: `honeychain_device_provisioning`
(file: `database/20261129_device_provisioning_migration.sql`) and
`device_pin_provisioning`
(file: `database/20261225_device_pin_provisioning_migration.sql`). The PIN
migration adds `physical_pin_hash`, `pin_failed_attempts`, `pin_locked_until`,
`pin_consumed_at` to the factory registry and `pin_verified_at`,
`pin_verified_by`, `pin_verification_expires_at` plus the `pin_verified` status
to claim sessions; it leaves existing active/provisioned devices working.

- `devices` gained `provisioning_status`, `claimed_by`, `claimed_at`,
  `activated_at`, `pending_rotation`, `token_rotated_at`, `token_revoked_at`,
  plus status/ownership indexes.
- `device_factory_registry` — factory trust anchor, status, registered device.
- `device_claim_sessions` — hashed setup token, PIN verification state
  (verified-at/by/expires), expiry, owner, hive and device links, one open
  session per device UID. Legacy `activation_code_hash` remains nullable for
  backward compatibility.
- `device_credentials` — current/pending/revoked token hashes, one active and
  one pending per device.
- All three new tables have RLS enabled and **no** `anon`/`authenticated`
  grants; only `service_role`/`postgres` and the application DB user access
  them. All SQL uses named parameters; no untrusted value is concatenated.

## 5. Request flow (summary)

1. ESP32 captive portal collects the farmer's Wi-Fi credentials **locally**.
2. ESP32 calls `POST /api/device-provisioning/bootstrap` over HTTPS.
3. Backend verifies the factory secret hash and opens a short-lived session.
4. Dashboard polls `GET /api/device-provisioning/discovered` every 10 s.
5. Farmer enters the physical PIN printed on the device; backend verifies it
   and binds the verification to that farmer for 5 minutes. The farmer then
   selects an owned hive and confirms assignment.
6. ESP32 polls `GET /api/device-provisioning/status` and receives its token once.
7. ESP32 posts telemetry with `X-Device-Token`; backend activates the device.
8. Dashboard shows the live reading (`Online · Last reading: Just now`).

See `Device-Provisioning-API-Contract.md` for exact payloads and error codes.

## 6. Backend implementation

| File | Role |
|---|---|
| `common/DeviceAuthService.java` | Token generation, SHA-256 hashing, bcrypt PIN hashing/verification, constant-time comparison, device authentication (rejects revoked) |
| `device/DeviceProvisioningDtos.java` | Wire DTOs; no hashes or session IDs in farmer-facing records |
| `device/DeviceProvisioningService.java` | Bootstrap, discovery, PIN verification, claim/assignment, status/token delivery, exchange, rotate, revoke, first-reading activation |
| `device/DeviceProvisioningController.java` | Device-facing endpoints and JWT-protected farmer endpoints |
| `device/DeviceController.java` | `POST /api/devices/{id}/token/rotate`, `/token/revoke` |
| `ingest/IngestService.java` | Activates provisioning state after an accepted reading |
| `config/SecurityConfig.java` | Permits only bootstrap/status/exchange without JWT; adds device headers to CORS |
| `src/test/.../DeviceProvisioningIntegrationTest.java` | Real-database, full-flow proof; transactional rollback, no residue |

## 7. Frontend implementation

| File | Role |
|---|---|
| `src/hooks/useDeviceProvisioning.ts` | Live discovery polling and claim call; no secrets in DTOs |
| `src/pages/HivesPage.tsx` | "New sensor discovered", Device UID, physical-PIN verification, then hive selection and confirmation |
| `src/pages/HiveDetailPage.tsx` | `Online` and `Last reading: …` for connected sensors |
| `src/hooks/useData.ts`, `src/lib/supabase.ts` | Carries device status/last-seen fields; hive reload after claim |
| `src/lib/apiClient.ts` | Adds `post()`; all browser calls still use the shared REST client |

## 8. Operational setup

Before a physical device can bootstrap, an operator must pre-provision its
identity. Compute the hashes outside the application, store **only** the
hashes, print the raw PIN on the physical device label, and deliver the raw
factory secret to the manufacturing/device process out-of-band:

```sql
-- Replace placeholders; never store raw secrets or the raw PIN in the repository.
-- physical_pin_hash is a bcrypt hash (cost 10, 60 chars, prefixed "$2a$"/"$2b$").
INSERT INTO public.device_factory_registry
    (device_uid, activation_secret_hash, physical_pin_hash, model, hardware_revision)
VALUES
    ('HC-002', '<lowercase sha256 hex of the factory secret>', '<bcrypt hash of the 6-digit PIN>', 'ESP32', 'rev1');
```

The bcrypt hash can be generated outside the application with any bcrypt tool
at cost 10; the Spring helper is `DeviceAuthService.hashPin("638291")`. Do not
store the raw PIN in the database or send it through any API.

To re-arm a device removed by its owner, the backend resets its registry row to
`factory_new`, clears the claim/consumed/lockout state, and re-arms the same
physical PIN. Rotating the factory secret remains an operator action outside
the public API.

## 9. Validation performed

- `mvn test` with the configured DB/JWT environment: **120 tests, 0 failures,
  0 errors, BUILD SUCCESS**. Includes tests for factory identity rejection,
  wrong secret, missing PIN configuration, wrong/expired/locked PINs,
  5-attempt lockout persisting across sessions, owner-bound PIN verification,
  hive ownership, single-delivery token, rotation, revocation, first-reading
  activation, harmless farmer/discovery payloads, JWT requirements, request
  validation, and a transactional real-database full-flow integration test
  that leaves no rows behind.
- `npm run build`: **exit 0** (TypeScript + Vite production build).

## 10. Known limitations / not claimed

- No ESP32 firmware source exists in this repository; the captive-portal
  implementation remains device-side work following the API contract.
- QR generation and blockchain anchoring are **not implemented**: batches stay
  `qr_status = pending` and `blockchain_status = not_anchored`.
- AI observations are advisory only; they cannot confirm harvests, certify
  quality, or write proofs.
- Sample/labelled rows remain visibly identified as sample data.
