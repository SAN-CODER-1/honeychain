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
import org.web3j.protocol.core.methods.response.EthGasPrice;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.tx.RawTransactionManager;
import org.web3j.tx.TransactionManager;
import org.web3j.utils.Numeric;

/**
 * web3j-backed client for the HoneyBatchRegistry contract on Polygon Amoy.
 * The signer private key stays in this server-side component and is never
 * logged, returned, or exposed to browser code.
 */
public class PolygonAmoyGateway implements AnchorChainGateway {

    private static final BigInteger FALLBACK_GAS_PRICE = BigInteger.valueOf(30_000_000_000L); // 30 Gwei
    private static final BigInteger FALLBACK_GAS_LIMIT = BigInteger.valueOf(300_000L);
    private static final BigInteger ZERO = BigInteger.ZERO;

    private final Web3j web3j;
    private final Credentials credentials;
    private final String contractAddress;
    private final long chainId;

    public PolygonAmoyGateway(String rpcUrl, String contractAddress, String signerPrivateKey, long chainId) {
        if (contractAddress == null || contractAddress.isBlank()) {
            throw new IllegalArgumentException("Contract address is required");
        }
        if (signerPrivateKey == null || signerPrivateKey.isBlank()) {
            throw new IllegalArgumentException("Signer key is required");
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

        BigInteger gasPrice = resolveGasPrice();
        BigInteger gasLimit = estimateGas(encoded);
        TransactionManager txManager = new RawTransactionManager(web3j, credentials, chainId);
        EthSendTransaction tx = txManager.sendTransaction(gasPrice, gasLimit, contractAddress, encoded, ZERO);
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
    public void close() {
        web3j.shutdown();
    }

    private BigInteger resolveGasPrice() {
        try {
            EthGasPrice response = web3j.ethGasPrice().send();
            if (!response.hasError() && response.getGasPrice() != null) {
                BigDecimal suggested = new BigDecimal(response.getGasPrice());
                // Add a 25% buffer so transactions are not dropped during fee spikes.
                return suggested.multiply(new BigDecimal("1.25")).toBigInteger();
            }
        } catch (Exception ignored) {
            // Fall back to a conservative fixed gas price.
        }
        return FALLBACK_GAS_PRICE;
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
