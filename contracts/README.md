# HoneyBatchRegistry (Polygon Amoy)

Solidity contract used by the Spring Boot outbox worker to anchor SHA-256
fingerprints of honey batch traceability snapshots.

## Contract surface

- `anchorBatch(string batchCode, bytes32 dataHash, uint64 version)` — authorized
  anchorer only. Versions must strictly increase per batch code; anchoring the
  same hash again under a higher version is rejected (the backend reuses the
  existing snapshot instead).
- `getAnchor(string batchCode)` — returns `(dataHash, version, anchoredAt, signer)`.
- `verifyBatch(string batchCode, bytes32 dataHash, uint64 version)` — view used by
  the worker during confirmation.
- `setAnchorer(address, bool)` / `transferOwnership(address)` — owner only.

Only the fingerprint, snapshot version, timestamp, and signer address are stored
on-chain. Telemetry, images, and personal data stay off-chain.

## Build and test

```bash
cd contracts
npm install
npm run compile
npm test
```

## Deploy to Polygon Amoy (chainId 80002)

Provide a funded Amoy signer only through the environment (never commit keys):

```bash
export POLYGON_AMOY_RPC_URL=https://rpc-amoy.polygon.technology
export POLYGON_SIGNER_PRIVATE_KEY=0x...
# Optional: authorize a separate low-balance hot wallet as anchorer instead of
# letting the backend use the owner/deployer key.
export POLYGON_ANCHORER_ADDRESS=0x...
npm run deploy:amoy
```

The deploy script:

- refuses to run on any chain other than Polygon Amoy (80002);
- validates `POLYGON_ANCHORER_ADDRESS` if provided and calls `setAnchorer(anchorer, true)`
  from the owner/deployer account;
- waits for the deployment receipt and prints the contract address, deploy tx hash,
  block number, deployer/owner, effective anchorer, and explorer link;
- writes a secret-free deployment record to `contracts/deployments/amoy.json`
  (network, chainId, contractAddress, deployer, anchorer, tx hashes, block, timestamp).

Record the printed contract address as `POLYGON_CONTRACT_ADDRESS` on the backend
and, when a separate anchorer was authorized, set `POLYGON_SIGNER_PRIVATE_KEY` to
that anchorer's key (never the owner key).

## Backend worker

Enable with:

```env
HONEYCHAIN_BLOCKCHAIN_ENABLED=true
POLYGON_AMOY_RPC_URL=https://rpc-amoy.polygon.technology
POLYGON_CONTRACT_ADDRESS=0x...
POLYGON_SIGNER_PRIVATE_KEY=0x...
POLYGON_CHAIN_ID=80002
POLYGON_CONFIRMATIONS=3
```

The worker stays disabled by default. It verifies the RPC chain id, claims outbox
jobs with `FOR UPDATE SKIP LOCKED`, retries transient submit errors with
exponential backoff, waits for the configured confirmations, then calls
`verifyBatch` before marking an anchor `confirmed`. A batch is only shown as
"Anchored and verified" when the stored snapshot, current batch data, and
on-chain fingerprint all agree.
