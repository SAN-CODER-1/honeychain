# Honey Chain Blockchain Runbook (Polygon Amoy)

This runbook covers deploying `HoneyBatchRegistry`, enabling the Spring Boot
anchoring worker, verifying a batch end to end, and operating the feature
safely. Blockchain is a verification layer only: raw telemetry, images, and
personal data never leave PostgreSQL.

## 1. Architecture at a glance

1. An authorized beekeeper clicks **Queue blockchain proof** for a batch.
2. `BlockchainService` builds a deterministic snapshot, computes its SHA-256
   fingerprint, stores a row in `public.blockchain_records`, and enqueues one
   job in `public.blockchain_outbox`.
3. The `BlockchainOutboxWorker` (disabled by default) claims the job with
   `FOR UPDATE SKIP LOCKED`, checks the contract state first, submits
   `anchorBatch(batchCode, dataHash, version)`, waits for the configured
   confirmations, and calls `verifyBatch` before marking the anchor
   `confirmed`.
4. The owner UI (`BatchDetailPage`, `BlockchainRecordsPage`) and the public
   page (`/verify/{batchCode}`) only report `verified` when the stored
   snapshot, the current batch record, and the anchored fingerprint agree.

## 2. Deploy the contract to Polygon Amoy (chainId 80002)

Requirements:

- A funded Amoy wallet (owner/deployer) with test POL.
- Optionally a second low-balance hot wallet to act as the backend anchorer.

```bash
cd contracts
npm install
npm test
export POLYGON_AMOY_RPC_URL=https://rpc-amoy.polygon.technology
export POLYGON_SIGNER_PRIVATE_KEY=0x...   # deployer/owner key for deployment
export POLYGON_ANCHORER_ADDRESS=0x...     # optional dedicated anchorer
npm run deploy:amoy
```

The script refuses non-80002 chains, authorizes `POLYGON_ANCHORER_ADDRESS` via
`setAnchorer(anchorer, true)` when provided, waits for receipts, and writes a
secret-free record to `contracts/deployments/amoy.json`. Keep that file
committed or archived; it must never contain private keys.

Record the printed contract address as `POLYGON_CONTRACT_ADDRESS` on the
backend. If a separate anchorer was configured, give the backend only that
anchorer's private key, never the owner key.

## 3. Backend configuration

Set these on the Spring Boot server (local `.env` or deployment secret store):

```env
HONEYCHAIN_BLOCKCHAIN_ENABLED=true
POLYGON_AMOY_RPC_URL=https://rpc-amoy.polygon.technology
POLYGON_CONTRACT_ADDRESS=0x...
POLYGON_SIGNER_PRIVATE_KEY=0x...          # anchorer key, server-side only
POLYGON_CHAIN_ID=80002
POLYGON_CONFIRMATIONS=3
```

Optional tuning:

| Variable | Default | Purpose |
| --- | --- | --- |
| `HONEYCHAIN_BLOCKCHAIN_POLL_MS` | `30000` | Worker cycle interval |
| `POLYGON_MAX_ATTEMPTS` | `5` | Retry attempts before failing an outbox job |
| `HONEYCHAIN_BLOCKCHAIN_RETRY_BASE_SECONDS` | `60` | Exponential retry base |
| `HONEYCHAIN_BLOCKCHAIN_RECEIPT_TIMEOUT_SECONDS` | `1800` | When to reconcile a missing receipt |
| `POLYGON_MAX_PRIORITY_FEE_GWEI` | `30` | EIP-1559 priority fee cap |
| `POLYGON_MAX_FEE_GWEI` | `100` | EIP-1559 max fee / legacy gas price cap |
| `POLYGON_NETWORK_NAME` | `Polygon Amoy Testnet` | Display label |
| `HONEYCHAIN_BLOCKCHAIN_PUBLIC_VERIFY_ENABLED` | `false` | Optional live read-only check on the public page |

Never put `POLYGON_SIGNER_PRIVATE_KEY` in the React app, firmware, logs, or
committed files.

## 4. Worker behavior

- Confirms the RPC chain id matches `POLYGON_CHAIN_ID` before every cycle; a
  mismatch skips the cycle and records the error in worker status.
- Before submitting, reads `getAnchor(batchCode)`:
  - exact hash/version already on-chain -> reconciles locally without
    resubmitting (recovers the prior tx hash if a successful receipt exists,
    otherwise records a chain-verified anchor with `transaction_hash = NULL`
    rather than fabricating one);
  - newer on-chain version -> permanently fails the stale outbox job;
  - no/older anchor -> submits.
- If submission throws (including `StaleVersion` or `SameHashAlreadyAnchored`
  reverts), re-reads the chain and reconciles or fails as above before
  backing off.
- Fees: EIP-1559 fees from `eth_feeHistory` bounded by the configured caps;
  falls back to a capped legacy gas price when fee history is unavailable.
- Confirmation requires a successful receipt to the configured contract,
  required confirmations, and `verifyBatch == true`. If a receipt is missing
  after the timeout, the worker checks live contract state and confirms only
  when hash/version match; otherwise the anchor fails as timed out/superseded.
- All state-changing SQL is guarded against stale outbox state.

## 5. Operations and observability

Admin-only endpoints (Supabase JWT of a user whose `profiles.role = 'admin'`):

- `GET /api/blockchain/worker/status` — enabled/configured flags, scheduler
  config, last run time/result/error, outbox and anchor counts by status.
  Never returns the signer key or RPC secrets.
- `POST /api/blockchain/worker/run` — runs one worker cycle immediately and
  returns the updated status plus `cycle_ran`. Returns 409 when the worker
  bean is disabled.

Non-admin users receive 403; unauthenticated requests receive 401.

## 6. Public verification (optional live check)

With `HONEYCHAIN_BLOCKCHAIN_PUBLIC_VERIFY_ENABLED=true`, the public endpoint
`GET /api/public/verify/{batchCode}` performs a read-only `eth_call` to
`verifyBatch` against the configured contract (no signer key required, strict
HTTP timeouts, result cached with the existing public verification cache).

- contract returns true -> `confirmed`, `verified: true`;
- contract returns false -> `verification_failed`, `verified: false`;
- RPC unavailable/timeout/chain mismatch -> `verification_unavailable`,
  `verified: false` (never falsely marked verified).

## 7. End-to-end acceptance test (one designated batch)

1. Start the backend with the section 3 environment and confirm logs show the
   worker listening.
2. As an authorized beekeeper, open a non-sample batch and click **Queue
   blockchain proof** (or `POST /api/batches/{id}/blockchain-records`).
3. Check `GET /api/blockchain/worker/status` (admin) for pending/completed
   counts and `last_result = "ok"`.
4. Wait for confirmations, then confirm the batch detail shows a transaction
   hash and verified state, and that the transaction exists on
   `https://amoy.polygonscan.com`.
5. Open `/verify/{batchCode}`: origin, harvest, events, fingerprint, contract,
   tx hash, block, and confirmations should be shown; no private fields.
6. Negative checks:
   - Change a mutable batch field after anchoring; public page must report
     `mismatch` and `verified: false`.
   - Tamper with `data_hash` or `snapshot_json` in the database; proof must
     fail verification (`verification_failed`/`mismatch`), never show verified.
   - Duplicate/retried outbox job for the same batch/version must not send a
     second transaction (reconciliation path).
7. Verify the public API response contains only allowlisted fields.

## 8. Troubleshooting

| Symptom | Check |
| --- | --- |
| Worker `last_result = "skipped"` | Contract address or signer key missing |
| `Expected chain 80002 but RPC reported ...` | Wrong RPC URL / chain id |
| Outbox repeatedly `pending` | RPC connectivity, fee caps too low, signer POL balance |
| Anchor failed `Unauthorized` | Backend signer is not owner or authorized anchorer |
| `StaleVersion` / newer version message | Another anchor for a newer snapshot exists; create/queue a new snapshot |
| Receipt timed out | RPC node dropped receipt; worker reconciles on later cycles |
| Public page `verification_unavailable` | RPC down or chain id mismatch; DB proof is not claimed verified |

## 9. Tests

Run without a live RPC or database:

```bash
cd server
mvn -B test -DexcludedGroups=integration

cd ../contracts
npm test
```

Relevant suites: `BlockchainOutboxWorkerTest` (claim/submit/retry/confirm,
reconciliation, stale version, receipt timeout), `PolygonAmoyGatewayTest`
(EIP-1559 fee math/caps and legacy fallback), `BlockchainOpsControllerTest`
(admin authorization), `PublicVerificationServiceTest` and
`OnChainVerificationServiceTest` (public proof evaluation and live-check
outcomes), and the Solidity contract tests.
