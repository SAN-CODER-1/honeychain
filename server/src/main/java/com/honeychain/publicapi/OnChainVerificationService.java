package com.honeychain.publicapi;

import jakarta.annotation.PreDestroy;
import java.math.BigInteger;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.FunctionReturnDecoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Bool;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.Type;
import org.web3j.abi.datatypes.Utf8String;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.abi.datatypes.generated.Uint64;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.methods.request.Transaction;
import org.web3j.protocol.core.methods.response.EthCall;
import org.web3j.protocol.http.HttpService;
import org.web3j.utils.Numeric;

/**
 * Optional read-only on-chain verification used by the public verification page.
 * Performs an {@code eth_call} to {@code verifyBatch} against the configured
 * Polygon Amoy contract with strict timeouts. It never signs transactions and
 * never requires the anchorer private key. Any RPC failure is reported as
 * unavailable rather than verified. Results are cached by the caller's existing
 * public verification cache.
 */
@Service
public class OnChainVerificationService {

    private static final Logger log = LoggerFactory.getLogger(OnChainVerificationService.class);

    public enum Outcome { CONFIRMED, MISMATCH, UNAVAILABLE }

    public record Result(Outcome outcome, String detail) {}

    private final boolean enabled;
    private final String rpcUrl;
    private final String contractAddress;
    private final long chainId;
    private volatile Web3j web3j;
    private volatile Long verifiedChainId;

    public OnChainVerificationService(
            @Value("${honeychain.blockchain.public-verify-enabled:false}") boolean enabled,
            @Value("${honeychain.blockchain.rpc-url:https://rpc-amoy.polygon.technology}") String rpcUrl,
            @Value("${honeychain.blockchain.contract-address:}") String contractAddress,
            @Value("${honeychain.blockchain.chain-id:80002}") long chainId) {
        this.enabled = enabled;
        this.rpcUrl = rpcUrl;
        this.contractAddress = contractAddress == null ? "" : contractAddress.trim();
        this.chainId = chainId;
    }

    public boolean enabled() {
        return enabled && !contractAddress.isBlank() && rpcUrl != null && !rpcUrl.isBlank();
    }

    public Result verify(String batchCode, String dataHashHex, long version, String recordedContract) {
        if (!enabled()) {
            return new Result(Outcome.UNAVAILABLE, "On-chain verification is not configured.");
        }
        if (batchCode == null || batchCode.isBlank() || dataHashHex == null || dataHashHex.isBlank() || version <= 0) {
            return new Result(Outcome.MISMATCH, "Stored proof is incomplete.");
        }
        if (recordedContract != null && !recordedContract.isBlank()
                && !recordedContract.equalsIgnoreCase(contractAddress)) {
            return new Result(Outcome.MISMATCH,
                    "Recorded contract address does not match the configured registry.");
        }
        try {
            Web3j client = client();
            if (!chainMatches(client)) {
                return new Result(Outcome.UNAVAILABLE, "RPC chain id does not match configured chain.");
            }
            byte[] hashBytes = Numeric.hexStringToByteArray(dataHashHex);
            Function function = new Function(
                    "verifyBatch",
                    List.of(new Utf8String(batchCode), new Bytes32(hashBytes), new Uint64(BigInteger.valueOf(version))),
                    List.of(new TypeReference<Bool>() {})
            );
            String encoded = FunctionEncoder.encode(function);
            EthCall call = client.ethCall(
                    Transaction.createEthCallTransaction(null, contractAddress, encoded),
                    DefaultBlockParameterName.LATEST
            ).send();
            if (call.hasError()) {
                log.warn("Public on-chain verification eth_call error: {}", call.getError().getMessage());
                return new Result(Outcome.UNAVAILABLE, "RPC returned an error.");
            }
            List<Type> decoded = FunctionReturnDecoder.decode(call.getValue(), function.getOutputParameters());
            if (decoded.isEmpty() || !(decoded.get(0) instanceof Bool result)) {
                return new Result(Outcome.MISMATCH, "Contract returned an unexpected result.");
            }
            return result.getValue()
                    ? new Result(Outcome.CONFIRMED, null)
                    : new Result(Outcome.MISMATCH, "Contract does not hold the recorded fingerprint.");
        } catch (Exception ex) {
            verifiedChainId = null;
            log.warn("Public on-chain verification unavailable: {}", ex.getMessage());
            return new Result(Outcome.UNAVAILABLE, "RPC request failed or timed out.");
        }
    }

    private boolean chainMatches(Web3j client) throws Exception {
        Long cached = verifiedChainId;
        if (cached != null) {
            return cached == chainId;
        }
        long actual = client.ethChainId().send().getChainId().longValueExact();
        verifiedChainId = actual;
        return actual == chainId;
    }

    private Web3j client() {
        Web3j existing = web3j;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (web3j == null) {
                OkHttpClient httpClient = new OkHttpClient.Builder()
                        .connectTimeout(5, TimeUnit.SECONDS)
                        .readTimeout(8, TimeUnit.SECONDS)
                        .writeTimeout(8, TimeUnit.SECONDS)
                        .callTimeout(12, TimeUnit.SECONDS)
                        .build();
                web3j = Web3j.build(new HttpService(rpcUrl, httpClient, false));
            }
            return web3j;
        }
    }

    @PreDestroy
    void shutdown() {
        Web3j existing = web3j;
        if (existing != null) {
            existing.shutdown();
        }
    }
}
