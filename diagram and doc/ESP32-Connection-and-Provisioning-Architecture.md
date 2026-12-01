# Honey Chain — ESP32 Connection &amp; Provisioning Architecture

**Date:** 2026-11-29  
**Scope:** Backend contract, database schema, dashboard flow, and operational procedure for connecting an ESP32 sensor to a farmer-owned hive. Firmware source is **not** in this repository; no firmware is claimed to be implemented, flashed, or field-tested here.

Companion files:

- `ESP32-Connection-Provisioning-Sequence.mmd` — end-to-end message sequence
- `ESP32-Provisioning-State-Machine.mmd` — lifecycle states
- `Honey-Chain-End-to-End-Architecture.mmd` — whole-system view
- `Device-Provisioning-API-Contract.md` — exact request/response shapes

## 1. Outcome

A farmer creates an apiary and hive, puts a new sensor into Wi-Fi setup mode,
sees **New sensor discovered — Sensor HC-002 — Ready** in the dashboard,
enters the 6-digit code shown by the sensor, chooses one of their own hives,
and the sensor becomes usable only after its **first successful reading**.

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
| Activation code (6 digits) | Hash only | Bootstrap response, then displayed by the sensor |
| Setup token | Hash only | Bootstrap response; invalidated after device token delivery |
| Device token | Hash only (`SHA-256`, lowercase hex) | Once via device status poll or rotation exchange |

`DeviceAuthService` compares hashes with `MessageDigest.isEqual` (constant
time) and rejects revoked devices. Tokens are 32 random bytes encoded as
base64url; codes are random 6-digit values.

## 3. Lifecycle

`device_factory_registry` and `devices.provisioning_status` are advanced in
the same transaction:

```
factory_new → discovered → assigned → provisioned → active → revoked
                  ↓            ↓           ↓
               expired      revoked     revoked
```

- Discovery window: **10 minutes**; a claimed session that is not provisioned
  within **24 hours** also expires.
- Claim allows **5** wrong activation codes before failing the session.
- Claim requires a hive owned by the JWT `sub` (`apiaries.created_by`).
- Claim creates **exactly one** `devices` row in `assigned` state.
- Status poll generates the device token, stores only its hash, clears the
  setup-token hash, and returns the token **once**.
- The first authenticated telemetry reading activates the device and session.
- Rotation is queued by the farmer and delivered on the next device poll.
- Revocation clears the device token hash and revokes all credential rows.

Existing devices were backfilled with `provisioning_status = 'active'` by the
migration so current telemetry keeps working unchanged.

## 4. Data model

Applied migration: `honeychain_device_provisioning`
(file: `database/20261129_device_provisioning_migration.sql`).

- `devices` gained `provisioning_status`, `claimed_by`, `claimed_at`,
  `activated_at`, `pending_rotation`, `token_rotated_at`, `token_revoked_at`,
  plus status/ownership indexes.
- `device_factory_registry` — factory trust anchor, status, registered device.
- `device_claim_sessions` — hashed code/setup token, attempts, expiry, owner,
  hive and device links, one open session per device UID.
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
5. Farmer enters the code and selects an owned hive; backend verifies both.
6. ESP32 polls `GET /api/device-provisioning/status` and receives its token once.
7. ESP32 posts telemetry with `X-Device-Token`; backend activates the device.
8. Dashboard shows the live reading (`Online · Last reading: Just now`).

See `Device-Provisioning-API-Contract.md` for exact payloads and error codes.

## 6. Backend implementation

| File | Role |
|---|---|
| `common/DeviceAuthService.java` | Token generation, SHA-256 hashing, constant-time comparison, device authentication (rejects revoked) |
| `device/DeviceProvisioningDtos.java` | Wire DTOs; no hashes or session IDs in farmer-facing records |
| `device/DeviceProvisioningService.java` | Bootstrap, discovery, claim, status/token delivery, exchange, rotate, revoke, first-reading activation |
| `device/DeviceProvisioningController.java` | Device-facing endpoints and JWT-protected farmer endpoints |
| `device/DeviceController.java` | `POST /api/devices/{id}/token/rotate`, `/token/revoke` |
| `ingest/IngestService.java` | Activates provisioning state after an accepted reading |
| `config/SecurityConfig.java` | Permits only bootstrap/status/exchange without JWT; adds device headers to CORS |
| `src/test/.../DeviceProvisioningIntegrationTest.java` | Real-database, full-flow proof; transactional rollback, no residue |

## 7. Frontend implementation

| File | Role |
|---|---|
| `src/hooks/useDeviceProvisioning.ts` | Live discovery polling and claim call; no secrets in DTOs |
| `src/pages/HivesPage.tsx` | "New sensor discovered", "Ready", "Connect to a hive", activation-code form |
| `src/pages/HiveDetailPage.tsx` | `Online` and `Last reading: …` for connected sensors |
| `src/hooks/useData.ts`, `src/lib/supabase.ts` | Carries device status/last-seen fields; hive reload after claim |
| `src/lib/apiClient.ts` | Adds `post()`; all browser calls still use the shared REST client |

## 8. Operational setup

Before a physical device can bootstrap, an operator must pre-provision its
identity. Compute the hash outside the application, store **only** the hash,
and deliver the raw secret to the manufacturing/device process out-of-band:

```sql
-- Replace placeholders; never store the raw secret in the repository.
INSERT INTO public.device_factory_registry
    (device_uid, activation_secret_hash, model, hardware_revision)
VALUES
    ('HC-002', '<lowercase sha256 hex of the one-time secret>', 'ESP32', 'rev1');
```

To re-authorise an expired/failed device, rotate its one-time secret in the
registry and reset its status to `factory_new` (with its registered device
cleared). No such operation is part of the application's public API.

## 9. Validation performed

- `mvn test` with the configured DB/JWT environment: **65 tests, 0 failures,
  0 errors, BUILD SUCCESS**. Includes new tests for factory identity rejection,
  wrong secret, code replay/attempts, hive ownership, single-delivery token,
  rotation, revocation, first-reading activation, harmless farmer payloads,
  JWT requirements, request validation, and a transactional real-database
  full-flow integration test that leaves no rows behind.
- `npm run lint`: **exit 0** (existing non-blocking React fast-refresh /
  set-state-in-effect warnings remain).
- `npm run build`: **exit 0** (2466 modules transformed).

## 10. Known limitations / not claimed

- No ESP32 firmware source exists in this repository; the captive-portal
  implementation remains device-side work following the API contract.
- QR generation and blockchain anchoring are **not implemented**: batches stay
  `qr_status = pending` and `blockchain_status = not_anchored`.
- AI observations are advisory only; they cannot confirm harvests, certify
  quality, or write proofs.
- Sample/labelled rows remain visibly identified as sample data.
