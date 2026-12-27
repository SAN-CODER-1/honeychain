package com.honeychain.batch;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Read-only operational view of the blockchain anchoring worker and queue.
 * Never exposes the signer key, RPC credentials, or raw transaction payloads.
 */
@Service
public class BlockchainOpsService {

    static final String OUTBOX_COUNTS_SQL = """
            SELECT status, COUNT(*) AS count
            FROM public.blockchain_outbox
            GROUP BY status
            """;

    static final String ANCHOR_COUNTS_SQL = """
            SELECT status, COUNT(*) AS count
            FROM public.blockchain_anchors
            GROUP BY status
            """;

    private final JdbcClient jdbc;
    private final ObjectProvider<BlockchainOutboxWorker> workers;
    private final boolean enabled;
    private final String network;
    private final String contractAddress;
    private final long chainId;
    private final int confirmations;

    public BlockchainOpsService(
            JdbcClient jdbc,
            ObjectProvider<BlockchainOutboxWorker> workers,
            @Value("${honeychain.blockchain.enabled:false}") boolean enabled,
            @Value("${honeychain.blockchain.network:Polygon Amoy Testnet}") String network,
            @Value("${honeychain.blockchain.contract-address:}") String contractAddress,
            @Value("${honeychain.blockchain.chain-id:80002}") long chainId,
            @Value("${honeychain.blockchain.confirmations:3}") int confirmations) {
        this.jdbc = jdbc;
        this.workers = workers;
        this.enabled = enabled;
        this.network = network;
        this.contractAddress = contractAddress == null ? "" : contractAddress.trim();
        this.chainId = chainId;
        this.confirmations = confirmations;
    }

    public Map<String, Object> status() {
        BlockchainOutboxWorker worker = workers.getIfAvailable();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", enabled);
        body.put("worker_active", worker != null);
        body.put("configured", worker != null && worker.isConfigured());
        BlockchainOutboxWorker.WorkerStatus workerStatus = worker == null ? null : worker.status();
        body.put("last_run_at", workerStatus == null ? null : workerStatus.lastRunAt());
        body.put("last_result", workerStatus == null ? "disabled" : workerStatus.lastResult());
        body.put("last_error", workerStatus == null ? null : workerStatus.lastError());
        body.put("network", network);
        body.put("chain_id", chainId);
        body.put("contract_address", contractAddress.isBlank() ? null : contractAddress);
        body.put("confirmations_required", confirmations);
        body.put("outbox", counts(OUTBOX_COUNTS_SQL));
        body.put("anchors", counts(ANCHOR_COUNTS_SQL));
        return body;
    }

    public Map<String, Object> runNow() {
        BlockchainOutboxWorker worker = workers.getIfAvailable();
        if (worker == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Blockchain worker is disabled. Set HONEYCHAIN_BLOCKCHAIN_ENABLED=true to activate it.");
        }
        boolean ran = worker.runCycleNow();
        Map<String, Object> body = new LinkedHashMap<>(status());
        body.put("cycle_ran", ran);
        return body;
    }

    private Map<String, Long> counts(String sql) {
        Map<String, Long> result = new LinkedHashMap<>();
        result.put("pending", 0L);
        result.put("processing", 0L);
        result.put("submitted", 0L);
        result.put("completed", 0L);
        result.put("failed", 0L);
        for (Map<String, Object> row : jdbc.sql(sql).query().listOfRows()) {
            Object status = row.get("status");
            Object count = row.get("count");
            if (status == null || !(count instanceof Number number)) {
                continue;
            }
            result.put(status.toString(), number.longValue());
        }
        return result;
    }
}
