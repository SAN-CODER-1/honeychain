# Honey Chain — ESP32 Device Provisioning API Contract

Status: **implemented in Spring Boot; device firmware source is not in this repository.**
This document is the server-side contract a firmware implementation must follow. It
does not claim that firmware was built, flashed, or field-tested.

All device-facing calls require HTTPS outside local development. JSON is
`SNAKE_CASE` (server `spring.jackson.property-naming-strategy=SNAKE_CASE`).

## 1. Trust model

| Secret | Where it originates | Stored server-side | Delivered |
|---|---|---|---|
| Factory activation secret | Manufacturing / operator, out-of-band | SHA-256 hex only in `device_factory_registry.activation_secret_hash` | Never sent by the server; sent by device in bootstrap |
| 6-digit activation code | Server, random per bootstrap | SHA-256 hex in `device_claim_sessions.activation_code_hash` | Once in bootstrap response; shown on device screen to farmer |
| Setup token | Server, 32 random bytes, base64url | SHA-256 hex in `device_claim_sessions.setup_token_hash` | Once in bootstrap response; cleared after the device receives its device token |
| Device token | Server, 32 random bytes, base64url | SHA-256 hex in `devices.device_token_hash` and `device_credentials.token_hash` | Once via status poll or credential exchange; never via farmer API |

No raw secret, code, or token is written to PostgreSQL, logs, the dashboard, or
public verification responses.

## 2. Device-facing endpoints (no dashboard JWT)

### `POST /api/device-provisioning/bootstrap` → `201`

```json
{
  "device_uid": "HC-002",
  "activation_secret": "<factory one-time secret>",
  "model": "ESP32",
  "firmware_version": "1.0.0"
}
```

Response:

```json
{
  "status": "discovered",
  "display_label": "HC-002",
  "model": "ESP32",
  "activation_code": "482913",
  "setup_token": "<base64url, one-time>",
  "expires_at": "2026-11-29T10:10:00Z"
}
```

The unknown or already-used identity returns `401`/`403`/`409` depending on the
reason. Discovery expires after **10 minutes**.

### `GET /api/device-provisioning/status?device_uid=HC-002`

Header: `X-Device-Setup-Token: <setup token from bootstrap>`

Response states:

| State | `device_token` | Meaning |
|---|---|---|
| `discovered` | `null` | Waiting for the farmer to claim the sensor |
| `assigned` | `null` | Claimed and assigned to a hive; not yet provisioned (normally transient) |
| `provisioned` | **token, once** | Store it securely; the setup token is now invalid |
| `active` | `null` | First reading accepted |
| `expired` | `null` | Restart sensor setup |

A replay of the setup token after delivery returns `401`.

### `POST /api/device-provisioning/credential-exchange`

Headers: `X-Device-Token: <current token>`
Body: `{ "device_uid": "HC-002" }`

Only succeeds when the farmer has requested rotation
(`devices.pending_rotation = true`). Response:
`{ "status": "rotated", "device_token": "<new token>" }`. The old token hash is
revoked immediately.

### Telemetry (existing, unchanged contract)

`POST /api/ingest/reading` and `POST /api/ingest/health` with
`X-Device-Token`. A first accepted reading transitions the device and claim
session to `active`. Readings remain deduplicated by `(device_id, recorded_at)`.

## 3. Farmer-facing endpoints (Supabase JWT required)

### `GET /api/device-provisioning/discovered`

```json
{ "devices": [
  { "display_label": "HC-002", "model": "ESP32", "status": "Ready",
    "discovered_at": "2026-11-29T10:00:00Z", "expires_at": "2026-11-29T10:10:00Z" }
] }
```

No session IDs, UUIDs, hashes, credentials, or endpoint URLs are returned.
The dashboard refreshes this list every 10 seconds.

### `POST /api/device-provisioning/claim`

```json
{
  "display_label": "HC-002",
  "activation_code": "482913",
  "hive_id": "<UUID of a hive the JWT owner owns>",
  "device_name": "Kitchen sensor"
}
```

Response: `{ "status": "assigned", "display_label": "HC-002", "hive_name": "Hive A", "message": "Sensor connected. Waiting for its first reading." }`

The hive is checked against `apiaries.created_by = JWT sub`. A foreign hive
returns `404`; five wrong codes return `429` and mark the session failed.

### `POST /api/devices/{id}/token/rotate` and `/token/revoke`

Rotation returns `{ "status": "pending", ... }`; the new secret is delivered
only to the device. Revocation clears the device token hash and revokes all
credential rows, returning no secret.
