package com.honeychain.batch;

/**
 * Minimal chain boundary used by {@link BlockchainOutboxWorker}. Keeping this
 * an interface lets the worker's claim, retry, and confirmation behavior be
 * unit-tested without a live Polygon RPC node.
 */
public interface AnchorChainGateway extends AutoCloseable {

    long chainId() throws Exception;

    String submitAnchor(String batchCode, String dataHashHex, long version) throws Exception;

    TxReceipt receipt(String transactionHash) throws Exception;

    long latestBlockNumber() throws Exception;

    boolean verifyAnchor(String batchCode, String dataHashHex, long version) throws Exception;

    @Override
    default void close() {}

    record TxReceipt(boolean found, boolean statusOk, long blockNumber, String to) {
        public static TxReceipt notFound() {
            return new TxReceipt(false, false, 0, null);
        }
    }
}
