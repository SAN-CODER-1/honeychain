package com.honeychain.batch;

import java.math.BigInteger;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.Utf8String;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.crypto.Credentials;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.http.HttpService;
import org.web3j.tx.RawTransactionManager;
import org.web3j.tx.TransactionManager;
import org.web3j.utils.Numeric;

/**
 * Polls public.blockchain_outbox and anchors pending SHA-256 batch hashes
 * on the HoneyBatchRegistry smart contract deployed to Polygon Amoy (chainId 80002).
 *
 * Enable with:
 *   honeychain.blockchain.enabled=true
 *   POLYGON_AMOY_RPC_URL=...
 *   POLYGON_CONTRACT_ADDRESS=0x...
 *   POLYGON_SIGNER_PRIVATE_KEY=0x...
 */
@Component
@ConditionalOnProperty(name = "honeychain.blockchain.enabled", havingValue = "true")
public class BlockchainOutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(BlockchainOutboxWorker.class);
    private static final long POLYGON_AMOY_CHAIN_ID = 80002L;
    private static final BigInteger GAS_LIMIT = BigInteger.valueOf(250_000L);
    private static final BigInteger GAS_PRICE_GWEI = BigInteger.valueOf(30_000_000_000L); // 30 Gwei

    private final JdbcClient jdbc;
    private final String rpcUrl;
    private final String contractAddress;
    private final String signerPrivateKey;

    public BlockchainOutboxWorker(
            JdbcClient jdbc,
            @Value("${POLYGON_AMOY_RPC_URL:https://rpc-amoy.polygon.technology}") String rpcUrl,
            @Value("${POLYGON_CONTRACT_ADDRESS:}") String contractAddress,
            @Value("${POLYGON_SIGNER_PRIVATE_KEY:}") String signerPrivateKey) {
        this.jdbc = jdbc;
        this.rpcUrl = rpcUrl;
        this.contractAddress = contractAddress;
        this.signerPrivateKey = signerPrivateKey;
    }

    @Scheduled(fixedDelayString = "${honeychain.blockchain.poll-ms:30000}")
    public void processPending() {
        if (contractAddress.isBlank() || signerPrivateKey.isBlank()) {
            log.warn("Blockchain worker enabled but POLYGON_CONTRACT_ADDRESS or POLYGON_SIGNER_PRIVATE_KEY is missing.");
            return;
        }

        List<Map<String, Object>> pending = jdbc.sql("""
                SELECT o.id AS outbox_id,
                       o.blockchain_record_id,
                       br.data_hash,
                       b.batch_code
                FROM public.blockchain_outbox o
                JOIN public.blockchain_records br ON br.id = o.blockchain_record_id
                JOIN public.honey_batches b ON b.id = br.batch_id
                WHERE o.status = 'pending'
                ORDER BY o.created_at ASC
                LIMIT 5
                """).query().listOfRows();

        if (pending.isEmpty()) {
            return;
        }

        Web3j web3j = Web3j.build(new HttpService(rpcUrl));
        try {
            Credentials credentials = Credentials.create(signerPrivateKey);
            TransactionManager txManager = new RawTransactionManager(web3j, credentials, POLYGON_AMOY_CHAIN_ID);

            for (Map<String, Object> row : pending) {
                UUID outboxId = (UUID) row.get("outbox_id");
                UUID recordId = (UUID) row.get("blockchain_record_id");
                String batchCode = (String) row.get("batch_code");
                String dataHashHex = (String) row.get("data_hash");

                try {
                    String txHash = submitAnchor(txManager, batchCode, dataHashHex);
                    jdbc.sql("""
                            INSERT INTO public.blockchain_anchors
                                (blockchain_record_id, network, contract_address, tx_hash, status)
                            VALUES (:rec, 'polygon-amoy', :contract, :tx, 'submitted')
                            """)
                            .param("rec", recordId)
                            .param("contract", contractAddress)
                            .param("tx", txHash)
                            .update();

                    jdbc.sql("""
                            UPDATE public.blockchain_outbox
                            SET status = 'submitted', updated_at = now()
                            WHERE id = :id
                            """).param("id", outboxId).update();

                    log.info("Anchored batch {} on Polygon Amoy: tx={}", batchCode, txHash);
                } catch (Exception ex) {
                    log.error("Failed to anchor outbox item {} for batch {}", outboxId, batchCode, ex);
                    jdbc.sql("""
                            UPDATE public.blockchain_outbox
                            SET status = 'failed', updated_at = now()
                            WHERE id = :id
                            """).param("id", outboxId).update();
                }
            }
        } finally {
            web3j.shutdown();
        }
    }

    private String submitAnchor(TransactionManager txManager, String batchCode, String dataHashHex) throws Exception {
        byte[] hashBytes = Numeric.hexStringToByteArray(dataHashHex);
        Function function = new Function(
                "anchorBatch",
                List.of(new Utf8String(batchCode), new Bytes32(hashBytes)),
                Collections.emptyList()
        );
        String encoded = FunctionEncoder.encode(function);
        EthSendTransaction tx = txManager.sendTransaction(GAS_PRICE_GWEI, GAS_LIMIT, contractAddress, encoded, BigInteger.ZERO);
        if (tx.hasError()) {
            throw new IllegalStateException("Polygon Amoy tx error: " + tx.getError().getMessage());
        }
        return tx.getTransactionHash();
    }
}
