package com.honeychain.batch;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls public.blockchain_outbox and anchors pending SHA-256 batch hashes
 * on the HoneyBatchRegistry smart contract deployed to Polygon Amoy (chainId 80002),
 * then confirms submitted transactions and verifies the on-chain fingerprint.
 *
 * Disabled by default. Enable with honeychain.blockchain.enabled=true and provide:
 *   POLYGON_AMOY_RPC_URL, POLYGON_CONTRACT_ADDRESS, POLYGON_SIGNER_PRIVATE_KEY.
 */
@Component
@ConditionalOnProperty(name = "honeychain.blockchain.enabled", havingValue = "true")
public class BlockchainOutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(BlockchainOutboxWorker.class);
    private static final int BATCH_SIZE = 5;
    private static final int CONFIRM_BATCH_SIZE = 10;
    private static final long STALE_LOCK_MINUTES = 10;
    private static final int MAX_ERROR_LENGTH = 500;

    static final String CLAIM_SQL = """
            WITH claimed AS (
                SELECT o.id, o.blockchain_record_id, o.attempts,
                       br.data_hash, br.snapshot_version, b.batch_code
                FROM public.blockchain_outbox o
                JOIN public.blockchain_records br ON br.id = o.blockchain_record_id
                JOIN public.honey_batches b ON b.id = br.batch_id
                WHERE (o.status = 'pending' AND o.available_at <= now())
                   OR (o.status = 'processing' AND o.locked_at IS NOT NULL
                       AND o.locked_at < now() - interval '10 minutes')
                ORDER BY o.created_at ASC
                LIMIT :limit
                FOR UPDATE OF o SKIP LOCKED
            )
            UPDATE public.blockchain_outbox o
            SET status = 'processing', locked_at = now(), attempts = o.attempts + 1, updated_at = now()
            FROM claimed c
            WHERE o.id = c.id
            RETURNING o.id AS outbox_id, c.blockchain_record_id, c.data_hash,
                      c.snapshot_version, c.batch_code, o.attempts
            """;

    static final String MARK_SUBMITTED_SQL = """
            WITH target AS (
                SELECT id FROM public.blockchain_outbox
                WHERE id = :outbox AND status = 'processing'
                FOR UPDATE
            ), ins AS (
                INSERT INTO public.blockchain_anchors
                    (blockchain_record_id, network, contract_address, transaction_hash, status, submitted_at, confirmation_count)
                SELECT :rec, :network, :contract, :tx, 'submitted', now(), 0
                FROM target
            )
            UPDATE public.blockchain_outbox
            SET status = 'submitted', locked_at = NULL, last_error = NULL, updated_at = now()
            WHERE id IN (SELECT id FROM target)
            """;

    static final String RETRY_SQL = """
            UPDATE public.blockchain_outbox
            SET status = :status,
                locked_at = NULL,
                last_error = :err,
                available_at = CASE WHEN :status = 'pending'
                    THEN now() + (CAST(:secs AS integer) * interval '1 second')
                    ELSE available_at END,
                updated_at = now()
            WHERE id = :id AND status = 'processing'
            """;

    static final String SUBMITTED_ANCHORS_SQL = """
            SELECT a.id AS anchor_id, a.transaction_hash, a.contract_address, a.blockchain_record_id,
                   br.data_hash, br.snapshot_version, b.batch_code,
                   a.submitted_at < now() - (CAST(:timeout AS integer) * interval '1 second') AS receipt_timed_out
            FROM public.blockchain_anchors a
            JOIN public.blockchain_records br ON br.id = a.blockchain_record_id
            JOIN public.honey_batches b ON b.id = br.batch_id
            WHERE a.status = 'submitted'
            ORDER BY a.created_at ASC
            LIMIT :limit
            """;

    static final String UPDATE_CONFIRMATIONS_SQL = """
            UPDATE public.blockchain_anchors
            SET block_number = :block, confirmation_count = :conf
            WHERE id = :anchor AND status = 'submitted'
            """;

    static final String MARK_CONFIRMED_SQL = """
            WITH upd AS (
                UPDATE public.blockchain_anchors
                SET status = 'confirmed', verified_at = now(), error_message = NULL,
                    block_number = :block, confirmation_count = :conf
                WHERE id = :anchor AND status = 'submitted'
                RETURNING blockchain_record_id
            )
            UPDATE public.blockchain_outbox o
            SET status = 'completed', locked_at = NULL, last_error = NULL, updated_at = now()
            FROM upd u
            WHERE o.blockchain_record_id = u.blockchain_record_id
              AND o.status = 'submitted'
            """;

    static final String MARK_ANCHOR_FAILED_SQL = """
            WITH upd AS (
                UPDATE public.blockchain_anchors
                SET status = 'failed', error_message = :err,
                    block_number = COALESCE(:block, block_number),
                    confirmation_count = :conf
                WHERE id = :anchor AND status = 'submitted'
                RETURNING blockchain_record_id
            )
            UPDATE public.blockchain_outbox o
            SET status = 'failed', locked_at = NULL, last_error = :err, updated_at = now()
            FROM upd u
            WHERE o.blockchain_record_id = u.blockchain_record_id
              AND o.status = 'submitted'
            """;

    private final JdbcClient jdbc;
    private final String contractAddress;
    private final String network;
    private final long configuredChainId;
    private final int requiredConfirmations;
    private final int maxAttempts;
    private final long retryBaseSeconds;
    private final long receiptTimeoutSeconds;
    private final Supplier<AnchorChainGateway> gatewayFactory;
    private final boolean configured;

    @Autowired
    public BlockchainOutboxWorker(
            JdbcClient jdbc,
            @Value("${honeychain.blockchain.rpc-url:https://rpc-amoy.polygon.technology}") String rpcUrl,
            @Value("${honeychain.blockchain.contract-address:}") String contractAddress,
            @Value("${honeychain.blockchain.signer-private-key:}") String signerPrivateKey,
            @Value("${honeychain.blockchain.chain-id:80002}") long chainId,
            @Value("${honeychain.blockchain.confirmations:3}") int confirmations,
            @Value("${honeychain.blockchain.max-attempts:5}") int maxAttempts,
            @Value("${honeychain.blockchain.retry-base-seconds:60}") long retryBaseSeconds,
            @Value("${honeychain.blockchain.receipt-timeout-seconds:1800}") long receiptTimeoutSeconds,
            @Value("${honeychain.blockchain.network:Polygon Amoy Testnet}") String network) {
        this(jdbc, contractAddress, network, chainId, confirmations, maxAttempts, retryBaseSeconds,
                receiptTimeoutSeconds,
                !contractAddress.isBlank() && !signerPrivateKey.isBlank(),
                () -> new PolygonAmoyGateway(rpcUrl, contractAddress, signerPrivateKey, chainId));
    }

    BlockchainOutboxWorker(
            JdbcClient jdbc,
            String contractAddress,
            String network,
            long chainId,
            int requiredConfirmations,
            int maxAttempts,
            long retryBaseSeconds,
            long receiptTimeoutSeconds,
            boolean configured,
            Supplier<AnchorChainGateway> gatewayFactory) {
        this.jdbc = jdbc;
        this.contractAddress = contractAddress == null ? "" : contractAddress.trim();
        this.network = network;
        this.configuredChainId = chainId;
        this.requiredConfirmations = Math.max(1, requiredConfirmations);
        this.maxAttempts = Math.max(1, maxAttempts);
        this.retryBaseSeconds = Math.max(1, retryBaseSeconds);
        this.receiptTimeoutSeconds = Math.max(60, receiptTimeoutSeconds);
        this.gatewayFactory = gatewayFactory;
        this.configured = configured && !this.contractAddress.isBlank();
    }

    @Scheduled(fixedDelayString = "${honeychain.blockchain.poll-ms:30000}")
    public void processPending() {
        runCycle();
    }

    void runCycle() {
        if (!configured) {
            log.warn("Blockchain worker enabled but POLYGON_CONTRACT_ADDRESS or POLYGON_SIGNER_PRIVATE_KEY is missing.");
            return;
        }
        AnchorChainGateway gateway = null;
        try {
            gateway = gatewayFactory.get();
            long actualChainId = gateway.chainId();
            if (actualChainId != configuredChainId) {
                log.error("Blockchain worker expected chain {}, but RPC reports {}. Skipping cycle.",
                        configuredChainId, actualChainId);
                return;
            }
            processOutbox(gateway);
            confirmAnchors(gateway);
        } catch (Exception ex) {
            log.error("Blockchain worker cycle failed", ex);
        } finally {
            if (gateway != null) {
                try {
                    gateway.close();
                } catch (Exception ignored) {
                    // Nothing else to do during shutdown of a per-cycle gateway.
                }
            }
        }
    }

    private void processOutbox(AnchorChainGateway gateway) {
        List<Map<String, Object>> claimed = jdbc.sql(CLAIM_SQL)
                .param("limit", BATCH_SIZE)
                .query().listOfRows();
        for (Map<String, Object> row : claimed) {
            UUID outboxId = (UUID) row.get("outbox_id");
            UUID recordId = (UUID) row.get("blockchain_record_id");
            String batchCode = String.valueOf(row.get("batch_code"));
            String dataHash = String.valueOf(row.get("data_hash"));
            long version = ((Number) row.get("snapshot_version")).longValue();
            int attempts = ((Number) row.get("attempts")).intValue();
            try {
                String txHash = gateway.submitAnchor(batchCode, dataHash, version);
                jdbc.sql(MARK_SUBMITTED_SQL)
                        .param("rec", recordId)
                        .param("network", network)
                        .param("contract", contractAddress)
                        .param("tx", txHash)
                        .param("outbox", outboxId)
                        .update();
                log.info("Submitted anchor for batch {} (v{}): tx={}", batchCode, version, txHash);
            } catch (Exception ex) {
                log.error("Failed to submit anchor for outbox item {} (batch {}, attempt {})",
                        outboxId, batchCode, attempts, ex);
                handleFailure(outboxId, attempts, ex);
            }
        }
    }

    private void handleFailure(UUID outboxId, int attempts, Exception error) {
        String message = errorMessage(error);
        if (attempts >= maxAttempts) {
            jdbc.sql(RETRY_SQL)
                    .param("status", "failed")
                    .param("err", message)
                    .param("secs", 0)
                    .param("id", outboxId)
                    .update();
            log.error("Outbox item {} permanently failed after {} attempts: {}", outboxId, attempts, message);
            return;
        }
        long backoff = Math.min(3600L, retryBaseSeconds * (1L << Math.min(10, attempts - 1)));
        jdbc.sql(RETRY_SQL)
                .param("status", "pending")
                .param("err", message)
                .param("secs", (int) backoff)
                .param("id", outboxId)
                .update();
        log.warn("Outbox item {} will retry in {}s (attempt {}/{})", outboxId, backoff, attempts, maxAttempts);
    }

    private void confirmAnchors(AnchorChainGateway gateway) throws Exception {
        List<Map<String, Object>> submitted = jdbc.sql(SUBMITTED_ANCHORS_SQL)
                .param("timeout", (int) receiptTimeoutSeconds)
                .param("limit", CONFIRM_BATCH_SIZE)
                .query().listOfRows();
        Long latestBlock = null;
        for (Map<String, Object> row : submitted) {
            UUID anchorId = (UUID) row.get("anchor_id");
            String txHash = row.get("transaction_hash") == null ? null : row.get("transaction_hash").toString();
            if (txHash == null || txHash.isBlank()) {
                continue;
            }
            try {
                AnchorChainGateway.TxReceipt receipt = gateway.receipt(txHash);
                if (!receipt.found()) {
                    if (Boolean.TRUE.equals(row.get("receipt_timed_out"))) {
                        failAnchor(anchorId, null, 0, "Transaction receipt not found before timeout.");
                        log.error("Anchor {} tx {} receipt not found before timeout", anchorId, txHash);
                    }
                    continue;
                }
                String expectedContract = row.get("contract_address") == null
                        ? contractAddress
                        : row.get("contract_address").toString();
                if (receipt.to() != null && !receipt.to().equalsIgnoreCase(expectedContract)) {
                    failAnchor(anchorId, receipt.blockNumber(), 0, "Transaction target does not match configured contract.");
                    continue;
                }
                if (!receipt.statusOk()) {
                    failAnchor(anchorId, receipt.blockNumber(), 0, "Transaction reverted on-chain.");
                    log.error("Anchor {} tx {} reverted", anchorId, txHash);
                    continue;
                }
                if (latestBlock == null) {
                    latestBlock = gateway.latestBlockNumber();
                }
                int confirmations = confirmations(latestBlock, receipt.blockNumber());
                jdbc.sql(UPDATE_CONFIRMATIONS_SQL)
                        .param("block", receipt.blockNumber())
                        .param("conf", confirmations)
                        .param("anchor", anchorId)
                        .update();
                if (confirmations < requiredConfirmations) {
                    continue;
                }
                String batchCode = String.valueOf(row.get("batch_code"));
                String dataHash = String.valueOf(row.get("data_hash"));
                long version = ((Number) row.get("snapshot_version")).longValue();
                boolean verified = gateway.verifyAnchor(batchCode, dataHash, version);
                if (!verified) {
                    failAnchor(anchorId, receipt.blockNumber(), confirmations,
                            "On-chain fingerprint does not match the recorded snapshot.");
                    log.error("Anchor {} tx {} failed on-chain hash verification", anchorId, txHash);
                    continue;
                }
                jdbc.sql(MARK_CONFIRMED_SQL)
                        .param("block", receipt.blockNumber())
                        .param("conf", confirmations)
                        .param("anchor", anchorId)
                        .update();
                log.info("Confirmed anchor for batch {} (v{}): tx={}, block={}, confirmations={}",
                        batchCode, version, txHash, receipt.blockNumber(), confirmations);
            } catch (Exception ex) {
                log.error("Could not confirm anchor {} (tx {})", anchorId, txHash, ex);
            }
        }
    }

    private void failAnchor(UUID anchorId, Long blockNumber, int confirmations, String message) {
        jdbc.sql(MARK_ANCHOR_FAILED_SQL)
                .param("err", message)
                .param("block", blockNumber)
                .param("conf", confirmations)
                .param("anchor", anchorId)
                .update();
    }

    private static int confirmations(long latestBlock, long txBlock) {
        if (txBlock <= 0 || latestBlock < txBlock) {
            return 0;
        }
        long diff = latestBlock - txBlock + 1;
        return diff > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) diff;
    }

    private static String errorMessage(Exception error) {
        String raw = error.getMessage();
        if (raw == null || raw.isBlank()) {
            raw = error.getClass().getSimpleName();
        }
        String compact = raw.replaceAll("\\s+", " ").trim();
        return compact.length() > MAX_ERROR_LENGTH ? compact.substring(0, MAX_ERROR_LENGTH) : compact;
    }
}
