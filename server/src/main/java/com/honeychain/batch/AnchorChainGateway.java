package com.honeychain.batch;

import java.util.Locale;

/**
 * Minimal chain boundary used by {@link BlockchainOutboxWorker}. Keeping this
 * an interface lets the worker's claim, retry, reconciliation, and confirmation
 * behavior be unit-tested without a live Polygon RPC node.
 */
public interface AnchorChainGateway extends AutoCloseable {

    long chainId() throws Exception;

    String submitAnchor(String batchCode, String dataHashHex, long version) throws Exception;

    TxReceipt receipt(String transactionHash) throws Exception;

    long latestBlockNumber() throws Exception;

    boolean verifyAnchor(String batchCode, String dataHashHex, long version) throws Exception;

    /**
     * Reads the current on-chain anchor for a batch code. Used before submitting
     * and while recovering timed-out submissions so the worker never resubmits
     * work that is already anchored and never mistakes a stale-version revert
     * for a transient failure.
     */
    AnchorState anchor(String batchCode) throws Exception;

    @Override
    default void close() {}

    record TxReceipt(boolean found, boolean statusOk, long blockNumber, String to) {
        public static TxReceipt notFound() {
            return new TxReceipt(false, false, 0, null);
        }
    }

    record AnchorState(long version, String dataHashHex, long anchoredAt, String signer) {
        public static AnchorState notFound() {
            return new AnchorState(0L, null, 0L, null);
        }

        public boolean found() {
            return version > 0;
        }

        public boolean matches(String expectedHashHex, long expectedVersion) {
            return version == expectedVersion
                    && normalizeHash(dataHashHex) != null
                    && normalizeHash(dataHashHex).equals(normalizeHash(expectedHashHex));
        }

        private static String normalizeHash(String value) {
            if (value == null) {
                return null;
            }
            String normalized = value.trim().toLowerCase(Locale.ROOT);
            if (normalized.startsWith("0x")) {
                normalized = normalized.substring(2);
            }
            return normalized.isEmpty() ? null : normalized;
        }
    }
}
