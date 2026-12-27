package com.honeychain.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

@ExtendWith(MockitoExtension.class)
class BlockchainOutboxWorkerTest {

    private static final UUID OUTBOX_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID RECORD_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID ANCHOR_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final String HASH = "a".repeat(64);

    @Mock
    private JdbcClient jdbc;

    private final List<SqlCall> calls = new ArrayList<>();
    private List<Map<String, Object>> claimedRows = List.of();
    private List<Map<String, Object>> submittedRows = List.of();
    private final FakeGateway gateway = new FakeGateway();
    private BlockchainOutboxWorker worker;

    @BeforeEach
    void setUp() {
        lenient().when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
        worker = new BlockchainOutboxWorker(
                jdbc, "0xcontract", "Polygon Amoy Testnet", 80002L, 3, 3, 60L, 1800L, true, () -> gateway);
    }

    @Test
    void transientFailureSchedulesRetryWithBackoff() {
        claimedRows = List.of(claimedRow(1));
        gateway.submitError = new IllegalStateException("rpc down");

        worker.runCycle();

        SqlCall call = singleCall("SET status = :status");
        assertThat(call.params.get("status")).isEqualTo("pending");
        assertThat(call.params.get("err")).isEqualTo("rpc down");
        assertThat(call.params.get("secs")).isEqualTo(60);
        assertThat(call.params.get("id")).isEqualTo(OUTBOX_ID);
    }

    @Test
    void backoffGrowsExponentiallyWithAttempts() {
        claimedRows = List.of(claimedRow(2));
        gateway.submitError = new IllegalStateException("still down");

        worker.runCycle();

        SqlCall call = singleCall("SET status = :status");
        assertThat(call.params.get("status")).isEqualTo("pending");
        assertThat(call.params.get("secs")).isEqualTo(120);
    }

    @Test
    void maxAttemptsMarksPermanentFailure() {
        claimedRows = List.of(claimedRow(3));
        gateway.submitError = new IllegalStateException("rpc down");

        worker.runCycle();

        SqlCall call = singleCall("SET status = :status");
        assertThat(call.params.get("status")).isEqualTo("failed");
        assertThat(call.params.get("err")).isEqualTo("rpc down");
    }

    @Test
    void successfulSubmissionStoresTransactionHash() {
        claimedRows = List.of(claimedRow(1));
        gateway.submittedTxHash = "0xabc123";

        worker.runCycle();

        SqlCall call = singleCall("INSERT INTO public.blockchain_anchors");
        assertThat(call.params.get("tx")).isEqualTo("0xabc123");
        assertThat(call.params.get("rec")).isEqualTo(RECORD_ID);
        assertThat(call.params.get("contract")).isEqualTo("0xcontract");
        assertThat(call.params.get("network")).isEqualTo("Polygon Amoy Testnet");
        assertThat(call.params.get("outbox")).isEqualTo(OUTBOX_ID);
        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("SET status = :status"));
    }

    @Test
    void confirmsAnchorAfterRequiredConfirmationsAndVerifiesOnChain() {
        submittedRows = List.of(submittedRow(false, false));
        gateway.receiptResult = new AnchorChainGateway.TxReceipt(true, true, 100L, "0xCONTRACT");
        gateway.latestBlock = 102L;
        gateway.verifyResult = true;

        worker.runCycle();

        SqlCall confirm = singleCall("SET status = 'confirmed'");
        assertThat(confirm.params.get("block")).isEqualTo(100L);
        assertThat(confirm.params.get("conf")).isEqualTo(3);
        assertThat(confirm.params.get("anchor")).isEqualTo(ANCHOR_ID);
        assertThat(gateway.verifiedVersion).isEqualTo(2L);
        assertThat(gateway.verifiedBatchCode).isEqualTo("HNY-001");
        assertThat(gateway.verifiedHash).isEqualTo(HASH);
        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("SET status = 'failed'"));
    }

    @Test
    void insufficientConfirmationsOnlyUpdateProgress() {
        submittedRows = List.of(submittedRow(false, false));
        gateway.receiptResult = new AnchorChainGateway.TxReceipt(true, true, 100L, "0xcontract");
        gateway.latestBlock = 100L;

        worker.runCycle();

        SqlCall progress = singleCall("SET block_number = :block");
        assertThat(progress.params.get("conf")).isEqualTo(1);
        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("SET status = 'confirmed'"));
        assertThat(gateway.verifyCalled).isFalse();
    }

    @Test
    void revertedTransactionFailsAnchor() {
        submittedRows = List.of(submittedRow(false, false));
        gateway.receiptResult = new AnchorChainGateway.TxReceipt(true, false, 100L, "0xcontract");

        worker.runCycle();

        SqlCall failed = singleCall("SET status = 'failed', error_message = :err");
        assertThat(failed.params.get("err")).isEqualTo("Transaction reverted on-chain.");
        assertThat(failed.params.get("anchor")).isEqualTo(ANCHOR_ID);
    }

    @Test
    void onChainHashMismatchFailsAnchor() {
        submittedRows = List.of(submittedRow(false, false));
        gateway.receiptResult = new AnchorChainGateway.TxReceipt(true, true, 100L, "0xcontract");
        gateway.latestBlock = 102L;
        gateway.verifyResult = false;

        worker.runCycle();

        SqlCall failed = singleCall("SET status = 'failed', error_message = :err");
        assertThat((String) failed.params.get("err")).contains("does not match");
        assertThat(failed.params.get("conf")).isEqualTo(3);
    }

    @Test
    void receiptTimeoutFailsAnchor() {
        submittedRows = List.of(submittedRow(true, false));
        gateway.receiptResult = AnchorChainGateway.TxReceipt.notFound();

        worker.runCycle();

        SqlCall failed = singleCall("SET status = 'failed', error_message = :err");
        assertThat((String) failed.params.get("err")).contains("not found");
    }

    @Test
    void missingReceiptBeforeTimeoutLeavesAnchorSubmitted() {
        submittedRows = List.of(submittedRow(false, false));
        gateway.receiptResult = AnchorChainGateway.TxReceipt.notFound();

        worker.runCycle();

        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("SET status = 'confirmed'"));
        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("SET status = 'failed'"));
    }

    @Test
    void wrongChainIdSkipsAllWork() {
        claimedRows = List.of(claimedRow(1));
        gateway.chain = 1L;

        worker.runCycle();

        assertThat(calls).isEmpty();
        assertThat(gateway.closed).isTrue();
    }

    @Test
    void unconfiguredWorkerDoesNothing() {
        worker = new BlockchainOutboxWorker(
                jdbc, "0xcontract", "Polygon Amoy Testnet", 80002L, 3, 3, 60L, 1800L, false, () -> gateway);
        worker.runCycle();
        assertThat(calls).isEmpty();
        assertThat(gateway.closed).isFalse();
    }

    @Test
    void alreadyAnchoredRecordIsReconciledWithoutResubmitting() {
        claimedRows = List.of(claimedRow(1));
        gateway.anchorState = new AnchorChainGateway.AnchorState(2L, "0x" + HASH, 123L, "0xsigner");

        worker.runCycle();

        assertThat(gateway.submitCalls).isZero();
        SqlCall reconcile = singleCall("INSERT INTO public.blockchain_anchors");
        assertThat(reconcile.params.get("rec")).isEqualTo(RECORD_ID);
        assertThat(reconcile.params.get("network")).isEqualTo("Polygon Amoy Testnet");
        assertThat(reconcile.params.get("contract")).isEqualTo("0xcontract");
        assertThat(reconcile.params.get("outbox")).isEqualTo(OUTBOX_ID);
        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("SET status = :status"));
        assertThat(gateway.verifiedVersion).isEqualTo(2L);
    }

    @Test
    void failedHistoricalSubmissionIsReconciledWhenItsReceiptSucceeded() {
        Map<String, Object> row = claimedRow(1);
        row.put("last_tx_hash", "0xoldtx");
        claimedRows = List.of(row);
        gateway.anchorState = new AnchorChainGateway.AnchorState(2L, HASH, 123L, "0xsigner");
        gateway.receiptsByTx.put("0xoldtx", new AnchorChainGateway.TxReceipt(true, true, 100L, "0xcontract"));
        gateway.latestBlock = 105L;

        worker.runCycle();

        assertThat(gateway.submitCalls).isZero();
        SqlCall reconcile = singleCall("WHERE transaction_hash = :tx");
        assertThat(reconcile.params.get("tx")).isEqualTo("0xoldtx");
        assertThat(reconcile.params.get("rec")).isEqualTo(RECORD_ID);
        assertThat(reconcile.params.get("block")).isEqualTo(100L);
        assertThat(reconcile.params.get("conf")).isEqualTo(6);
        assertThat(reconcile.params.get("outbox")).isEqualTo(OUTBOX_ID);
        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("INSERT INTO public.blockchain_anchors"));
    }

    @Test
    void newerOnChainVersionFailsOutboxWithoutSubmitting() {
        claimedRows = List.of(claimedRow(1));
        gateway.anchorState = new AnchorChainGateway.AnchorState(4L, "0x" + "b".repeat(64), 200L, "0xsigner");

        worker.runCycle();

        assertThat(gateway.submitCalls).isZero();
        SqlCall failed = singleCall("SET status = :status");
        assertThat(failed.params.get("status")).isEqualTo("failed");
        assertThat((String) failed.params.get("err")).contains("newer snapshot version (v4)");
    }

    @Test
    void submitFailureReconcilesWhenChainAlreadyHasTheAnchor() {
        claimedRows = List.of(claimedRow(1));
        gateway.anchorSequence.add(AnchorChainGateway.AnchorState.notFound());
        gateway.anchorSequence.add(new AnchorChainGateway.AnchorState(2L, HASH, 123L, "0xsigner"));
        gateway.submitError = new IllegalStateException("execution reverted");

        worker.runCycle();

        assertThat(gateway.submitCalls).isEqualTo(1);
        singleCall("INSERT INTO public.blockchain_anchors");
        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("SET status = :status"));
    }

    @Test
    void submitStaleVersionFailureMarksPermanentWhenNewerVersionExists() {
        claimedRows = List.of(claimedRow(1));
        gateway.anchorSequence.add(AnchorChainGateway.AnchorState.notFound());
        gateway.anchorSequence.add(new AnchorChainGateway.AnchorState(4L, "0x" + "b".repeat(64), 200L, "0xsigner"));
        gateway.submitError = new IllegalStateException("execution reverted");

        worker.runCycle();

        SqlCall failed = singleCall("SET status = :status");
        assertThat(failed.params.get("status")).isEqualTo("failed");
        assertThat((String) failed.params.get("err")).contains("newer snapshot version (v4)");
    }

    @Test
    void receiptTimeoutIsConfirmedWhenContractStateAlreadyMatches() {
        submittedRows = List.of(submittedRow(true, false));
        gateway.receiptResult = AnchorChainGateway.TxReceipt.notFound();
        gateway.anchorState = new AnchorChainGateway.AnchorState(2L, HASH, 123L, "0xsigner");

        worker.runCycle();

        SqlCall confirm = singleCall("SET status = 'confirmed'");
        assertThat(confirm.params.get("anchor")).isEqualTo(ANCHOR_ID);
        assertThat(calls).noneSatisfy(c -> assertThat(c.sql).contains("SET status = 'failed'"));
        assertThat(gateway.verifiedVersion).isEqualTo(2L);
    }

    @Test
    void receiptTimeoutFailsWhenSupersededByNewerOnChainVersion() {
        submittedRows = List.of(submittedRow(true, false));
        gateway.receiptResult = AnchorChainGateway.TxReceipt.notFound();
        gateway.anchorState = new AnchorChainGateway.AnchorState(3L, "0x" + "b".repeat(64), 123L, "0xsigner");

        worker.runCycle();

        SqlCall failed = singleCall("SET status = 'failed', error_message = :err");
        assertThat((String) failed.params.get("err")).contains("newer snapshot version (v3)");
        assertThat(gateway.verifyCalled).isFalse();
    }

    @Test
    void stateChangingSqlIsGuardedAgainstStaleOutboxState() {
        assertThat(BlockchainOutboxWorker.MARK_SUBMITTED_SQL)
                .contains("status = 'processing'")
                .contains("WHERE id IN (SELECT id FROM target)");
        assertThat(BlockchainOutboxWorker.RETRY_SQL).contains("AND status = 'processing'");
        assertThat(BlockchainOutboxWorker.MARK_CONFIRMED_SQL).contains("AND o.status = 'submitted'");
        assertThat(BlockchainOutboxWorker.MARK_ANCHOR_FAILED_SQL).contains("AND o.status = 'submitted'");
        assertThat(BlockchainOutboxWorker.MARK_RECONCILED_FROM_TX_SQL).contains("AND o.status = 'processing'");
        assertThat(BlockchainOutboxWorker.MARK_RECONCILED_CHAIN_SQL).contains("status = 'processing'");
        assertThat(BlockchainOutboxWorker.MARK_CONFIRMED_FROM_CHAIN_SQL).contains("AND o.status = 'submitted'");
    }

    @Test
    void confirmationsCalculationIsBounded() {
        submittedRows = List.of(submittedRow(false, false));
        gateway.receiptResult = new AnchorChainGateway.TxReceipt(true, true, 100L, "0xcontract");
        gateway.latestBlock = 99L;

        worker.runCycle();

        SqlCall progress = singleCall("SET block_number = :block");
        assertThat(progress.params.get("conf")).isEqualTo(0);
    }

    private Map<String, Object> claimedRow(int attempts) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("outbox_id", OUTBOX_ID);
        row.put("blockchain_record_id", RECORD_ID);
        row.put("data_hash", HASH);
        row.put("snapshot_version", 2);
        row.put("batch_code", "HNY-001");
        row.put("attempts", attempts);
        return row;
    }

    private Map<String, Object> submittedRow(boolean timedOut, boolean ignored) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("anchor_id", ANCHOR_ID);
        row.put("transaction_hash", "0xabc123");
        row.put("contract_address", "0xcontract");
        row.put("blockchain_record_id", RECORD_ID);
        row.put("data_hash", HASH);
        row.put("snapshot_version", 2);
        row.put("batch_code", "HNY-001");
        row.put("receipt_timed_out", timedOut);
        return row;
    }

    private SqlCall singleCall(String sqlFragment) {
        List<SqlCall> matches = calls.stream().filter(call -> call.sql.contains(sqlFragment)).toList();
        assertThat(matches).as("SQL calls matching '%s' in %s", sqlFragment, calls).hasSize(1);
        return matches.get(0);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        SqlCall call = new SqlCall(sql);
        calls.add(call);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> {
            call.params.put(invocation.getArgument(0), invocation.getArgument(1));
            return spec;
        }).when(spec).param(anyString(), any());

        lenient().when(spec.query()).thenAnswer(invocation -> {
            JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
            when(result.listOfRows()).thenAnswer(ignored -> rowsFor(sql));
            return result;
        });
        lenient().when(spec.update()).thenReturn(1);
        return spec;
    }

    private List<Map<String, Object>> rowsFor(String sql) {
        if (sql.contains("WITH claimed AS")) {
            return claimedRows;
        }
        if (sql.contains("FROM public.blockchain_anchors a")) {
            return submittedRows;
        }
        return List.of();
    }

    private static final class SqlCall {
        final String sql;
        final Map<String, Object> params = new LinkedHashMap<>();

        SqlCall(String sql) {
            this.sql = sql;
        }

        @Override
        public String toString() {
            return sql + " " + params;
        }
    }

    private static final class FakeGateway implements AnchorChainGateway {
        long chain = 80002L;
        long latestBlock = 0L;
        String submittedTxHash = "0xsubmitted";
        Exception submitError;
        int submitCalls = 0;
        TxReceipt receiptResult = TxReceipt.notFound();
        final Map<String, TxReceipt> receiptsByTx = new LinkedHashMap<>();
        AnchorState anchorState = AnchorState.notFound();
        final List<AnchorState> anchorSequence = new ArrayList<>();
        int anchorCalls = 0;
        boolean verifyResult = true;
        boolean verifyCalled = false;
        boolean closed = false;
        String verifiedBatchCode;
        String verifiedHash;
        long verifiedVersion;

        @Override
        public long chainId() {
            return chain;
        }

        @Override
        public String submitAnchor(String batchCode, String dataHashHex, long version) throws Exception {
            submitCalls++;
            if (submitError != null) {
                throw submitError;
            }
            return submittedTxHash;
        }

        @Override
        public TxReceipt receipt(String transactionHash) {
            TxReceipt byTx = receiptsByTx.get(transactionHash);
            return byTx != null ? byTx : receiptResult;
        }

        @Override
        public long latestBlockNumber() {
            return latestBlock;
        }

        @Override
        public AnchorState anchor(String batchCode) {
            int index = anchorCalls++;
            if (index < anchorSequence.size()) {
                return anchorSequence.get(index);
            }
            return anchorState;
        }

        @Override
        public boolean verifyAnchor(String batchCode, String dataHashHex, long version) {
            verifyCalled = true;
            verifiedBatchCode = batchCode;
            verifiedHash = dataHashHex;
            verifiedVersion = version;
            return verifyResult;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
