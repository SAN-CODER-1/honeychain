package com.honeychain.batch;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.FunctionReturnDecoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Bool;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.Type;
import org.web3j.abi.datatypes.Utf8String;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.abi.datatypes.generated.Uint64;
import org.web3j.crypto.Credentials;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.methods.request.Transaction;
import org.web3j.protocol.core.methods.response.EthCall;
import org.web3j.protocol.core.methods.response.EthEstimateGas;
import org.web3j.protocol.core.methods.response.EthFeeHistory;
import org.web3j.protocol.core.methods.response.EthGasPrice;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.tx.RawTransactionManager;
import org.web3j.utils.Numeric;

/**
 * web3j-backed client for the HoneyBatchRegistry contract on Polygon Amoy.
 * The signer private key stays in this server-side component and is never
 * logged, returned, or exposed to browser code.
 */
public class PolygonAmoyGateway implements AnchorChainGateway {

    private static final BigInteger GWEI = BigInteger.valueOf(1_000_000_000L);
    private static final BigInteger FALLBACK_GAS_PRICE = GWEI.multiply(BigInteger.valueOf(30));
    private static final BigInteger DEFAULT_MAX_PRIORITY_FEE = GWEI.multiply(BigInteger.valueOf(30));
    private static final BigInteger FALLBACK_GAS_LIMIT = BigInteger.valueOf(300_000L);
    private static final BigInteger ZERO = BigInteger.ZERO;

    private final Web3j web3j;
    private final Credentials credentials;
    private final String contractAddress;
    private final long chainId;
    private final BigInteger maxPriorityFeePerGasCap;
    private final BigInteger maxFeePerGasCap;

    public PolygonAmoyGateway(String rpcUrl, String contractAddress, String signerPrivateKey, long chainId) {
        this(rpcUrl, contractAddress, signerPrivateKey, chainId,
                GWEI.multiply(BigInteger.valueOf(30)), GWEI.multiply(BigInteger.valueOf(100)));
    }

    public PolygonAmoyGateway(
            String rpcUrl,
            String contractAddress,
            String signerPrivateKey,
            long chainId,
            BigInteger maxPriorityFeePerGasCap,
            BigInteger maxFeePerGasCap) {
        if (contractAddress == null || contractAddress.isBlank()) {
            throw new IllegalArgumentException("Contract address is required");
        }
        if (signerPrivateKey == null || signerPrivateKey.isBlank()) {
            throw new IllegalArgumentException("Signer key is required");
        }
        if (maxPriorityFeePerGasCap == null || maxPriorityFeePerGasCap.signum() <= 0
                || maxFeePerGasCap == null || maxFeePerGasCap.signum() <= 0) {
            throw new IllegalArgumentException("Fee caps must be positive");
        }
        OkHttpClient httpClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .callTimeout(40, TimeUnit.SECONDS)
                .build();
        this.web3j = Web3j.build(new HttpService(rpcUrl, httpClient, false));
        this.credentials = Credentials.create(signerPrivateKey);
        this.contractAddress = contractAddress;
        this.chainId = chainId;
        this.maxPriorityFeePerGasCap = maxPriorityFeePerGasCap;
        this.maxFeePerGasCap = maxFeePerGasCap;
    }

    @Override
    public long chainId() throws Exception {
        return web3j.ethChainId().send().getChainId().longValueExact();
    }

    @Override
    public String submitAnchor(String batchCode, String dataHashHex, long version) throws Exception {
        byte[] hashBytes = Numeric.hexStringToByteArray(dataHashHex);
        Function function = new Function(
                "anchorBatch",
                List.of(new Utf8String(batchCode), new Bytes32(hashBytes), new Uint64(BigInteger.valueOf(version))),
                Collections.emptyList()
        );
        String encoded = FunctionEncoder.encode(function);

        BigInteger gasLimit = estimateGas(encoded);
        RawTransactionManager txManager = new RawTransactionManager(web3j, credentials, chainId);
        FeeData fees = resolveEip1559Fees();
        EthSendTransaction tx;
        if (fees != null) {
            tx = txManager.sendEIP1559Transaction(chainId, fees.maxPriorityFeePerGas(), fees.maxFeePerGas(),
                    gasLimit, contractAddress, encoded, ZERO, false);
        } else {
            tx = txManager.sendTransaction(resolveGasPrice(), gasLimit, contractAddress, encoded, ZERO);
        }
        if (tx.hasError()) {
            throw new IllegalStateException("Polygon Amoy transaction error: " + tx.getError().getMessage());
        }
        String txHash = tx.getTransactionHash();
        if (txHash == null || txHash.isBlank()) {
            throw new IllegalStateException("Polygon Amoy returned no transaction hash");
        }
        return txHash;
    }

    @Override
    public TxReceipt receipt(String transactionHash) throws Exception {
        Optional<TransactionReceipt> result = web3j.ethGetTransactionReceipt(transactionHash).send().getTransactionReceipt();
        if (result.isEmpty()) {
            return TxReceipt.notFound();
        }
        TransactionReceipt receipt = result.get();
        return new TxReceipt(
                true,
                receipt.isStatusOK(),
                receipt.getBlockNumber() == null ? 0L : receipt.getBlockNumber().longValueExact(),
                receipt.getTo());
    }

    @Override
    public long latestBlockNumber() throws Exception {
        return web3j.ethBlockNumber().send().getBlockNumber().longValueExact();
    }

    @Override
    public boolean verifyAnchor(String batchCode, String dataHashHex, long version) throws Exception {
        byte[] hashBytes = Numeric.hexStringToByteArray(dataHashHex);
        Function function = new Function(
                "verifyBatch",
                List.of(new Utf8String(batchCode), new Bytes32(hashBytes), new Uint64(BigInteger.valueOf(version))),
                List.of(new TypeReference<Bool>() {})
        );
        String encoded = FunctionEncoder.encode(function);
        EthCall call = web3j.ethCall(
                Transaction.createEthCallTransaction(credentials.getAddress(), contractAddress, encoded),
                DefaultBlockParameterName.LATEST
        ).send();
        if (call.hasError()) {
            throw new IllegalStateException("Polygon Amoy eth_call error: " + call.getError().getMessage());
        }
        List<Type> decoded = FunctionReturnDecoder.decode(call.getValue(), function.getOutputParameters());
        if (decoded.isEmpty() || !(decoded.get(0) instanceof Bool result)) {
            return false;
        }
        return result.getValue();
    }

    @Override
    public AnchorState anchor(String batchCode) throws Exception {
        Function function = new Function(
                "getAnchor",
                List.of(new Utf8String(batchCode)),
                List.of(
                        new TypeReference<Bytes32>() {},
                        new TypeReference<Uint64>() {},
                        new TypeReference<Uint64>() {},
                        new TypeReference<Address>() {}
                )
        );
        String encoded = FunctionEncoder.encode(function);
        EthCall call = web3j.ethCall(
                Transaction.createEthCallTransaction(credentials.getAddress(), contractAddress, encoded),
                DefaultBlockParameterName.LATEST
        ).send();
        if (call.hasError()) {
            throw new IllegalStateException("Polygon Amoy eth_call error: " + call.getError().getMessage());
        }
        List<Type> decoded = FunctionReturnDecoder.decode(call.getValue(), function.getOutputParameters());
        if (decoded.size() < 4) {
            return AnchorState.notFound();
        }
        byte[] hashBytes = ((Bytes32) decoded.get(0)).getValue();
        long version = ((Uint64) decoded.get(1)).getValue().longValueExact();
        long anchoredAt = ((Uint64) decoded.get(2)).getValue().longValueExact();
        String signer = ((Address) decoded.get(3)).getValue();
        if (version <= 0) {
            return AnchorState.notFound();
        }
        return new AnchorState(version, Numeric.toHexStringNoPrefix(hashBytes), anchoredAt, signer);
    }

    @Override
    public void close() {
        web3j.shutdown();
    }

    record FeeData(BigInteger maxPriorityFeePerGas, BigInteger maxFeePerGas) {}

    /**
     * Computes EIP-1559 fees from the latest base fee and reward percentile,
     * bounded by configured caps. Returns null when fee history is unusable so
     * the caller can fall back to a capped legacy transaction.
     */
    static FeeData computeEip1559Fees(
            List<BigInteger> baseFeesPerGas,
            List<List<BigInteger>> rewards,
            BigInteger maxPriorityFeeCap,
            BigInteger maxFeeCap,
            BigInteger defaultPriorityFee) {
        if (baseFeesPerGas == null || baseFeesPerGas.isEmpty()
                || maxPriorityFeeCap == null || maxPriorityFeeCap.signum() <= 0
                || maxFeeCap == null || maxFeeCap.signum() <= 0) {
            return null;
        }
        BigInteger nextBaseFee = baseFeesPerGas.get(baseFeesPerGas.size() - 1);
        if (nextBaseFee == null || nextBaseFee.signum() < 0 || nextBaseFee.compareTo(maxFeeCap) > 0) {
            return null;
        }
        BigInteger priority = defaultPriorityFee == null || defaultPriorityFee.signum() <= 0
                ? DEFAULT_MAX_PRIORITY_FEE
                : defaultPriorityFee;
        if (rewards != null && !rewards.isEmpty()) {
            List<BigInteger> firstBlockRewards = rewards.get(0);
            if (firstBlockRewards != null && !firstBlockRewards.isEmpty() && firstBlockRewards.get(0) != null) {
                priority = firstBlockRewards.get(0).max(BigInteger.ONE);
            }
        }
        priority = priority.min(maxPriorityFeeCap);
        BigInteger maxFee = nextBaseFee.multiply(BigInteger.TWO).add(priority).min(maxFeeCap);
        if (maxFee.compareTo(nextBaseFee) < 0) {
            maxFee = nextBaseFee;
        }
        if (priority.compareTo(maxFee) > 0) {
            priority = maxFee;
        }
        return new FeeData(priority, maxFee);
    }

    static BigInteger capLegacyGasPrice(BigInteger suggestedGasPrice, BigInteger maxFeeCap) {
        BigInteger effectiveCap = maxFeeCap == null || maxFeeCap.signum() <= 0 ? FALLBACK_GAS_PRICE : maxFeeCap;
        if (suggestedGasPrice == null || suggestedGasPrice.signum() <= 0) {
            return FALLBACK_GAS_PRICE.min(effectiveCap);
        }
        // Add a 25% buffer so transactions are not dropped during fee spikes, never above the cap.
        BigInteger buffered = new BigDecimal(suggestedGasPrice)
                .multiply(new BigDecimal("1.25"))
                .toBigInteger();
        return buffered.min(effectiveCap);
    }

    private FeeData resolveEip1559Fees() {
        try {
            EthFeeHistory response = web3j.ethFeeHistory(1, DefaultBlockParameterName.LATEST, List.of(50.0)).send();
            if (response.hasError() || response.getFeeHistory() == null) {
                return null;
            }
            EthFeeHistory.FeeHistory history = response.getFeeHistory();
            return computeEip1559Fees(history.getBaseFeePerGas(), history.getReward(),
                    maxPriorityFeePerGasCap, maxFeePerGasCap, DEFAULT_MAX_PRIORITY_FEE);
        } catch (Exception ignored) {
            return null;
        }
    }

    private BigInteger resolveGasPrice() {
        try {
            EthGasPrice response = web3j.ethGasPrice().send();
            if (!response.hasError() && response.getGasPrice() != null) {
                return capLegacyGasPrice(response.getGasPrice(), maxFeePerGasCap);
            }
        } catch (Exception ignored) {
            // Fall back to a conservative fixed gas price, still bounded by the configured cap.
        }
        return capLegacyGasPrice(null, maxFeePerGasCap);
    }

    private BigInteger estimateGas(String encoded) {
        try {
            Transaction estimateTx = Transaction.createEthCallTransaction(
                    credentials.getAddress(), contractAddress, encoded);
            EthEstimateGas estimate = web3j.ethEstimateGas(estimateTx).send();
            if (!estimate.hasError() && estimate.getAmountUsed() != null) {
                BigDecimal buffered = new BigDecimal(estimate.getAmountUsed())
                        .multiply(new BigDecimal("1.25"));
                BigInteger limit = buffered.toBigInteger();
                return limit.compareTo(FALLBACK_GAS_LIMIT) > 0 ? limit : FALLBACK_GAS_LIMIT;
            }
        } catch (Exception ignored) {
            // Fall back to a fixed gas limit.
        }
        return FALLBACK_GAS_LIMIT;
    }
}
