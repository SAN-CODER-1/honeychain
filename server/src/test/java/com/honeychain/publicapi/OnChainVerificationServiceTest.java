package com.honeychain.publicapi;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OnChainVerificationServiceTest {

    private static final String HASH = "a".repeat(64);

    @Test
    void disabledByDefault() {
        OnChainVerificationService service = new OnChainVerificationService(
                false, "http://localhost:8545", "0xabc", 80002);
        assertThat(service.enabled()).isFalse();
        assertThat(service.verify("BATCH-1", HASH, 1, null).outcome())
                .isEqualTo(OnChainVerificationService.Outcome.UNAVAILABLE);
    }

    @Test
    void notEnabledWithoutContractAddress() {
        OnChainVerificationService service = new OnChainVerificationService(
                true, "http://localhost:8545", "", 80002);
        assertThat(service.enabled()).isFalse();
    }

    @Test
    void recordedContractMismatchFailsWithoutRpcCall() {
        OnChainVerificationService service = new OnChainVerificationService(
                true, "http://127.0.0.1:1", "0xabc", 80002);
        OnChainVerificationService.Result result =
                service.verify("BATCH-1", HASH, 1, "0xdef");
        assertThat(result.outcome()).isEqualTo(OnChainVerificationService.Outcome.MISMATCH);
        assertThat(result.detail()).contains("contract address");
    }

    @Test
    void incompleteProofFailsWithoutRpcCall() {
        OnChainVerificationService service = new OnChainVerificationService(
                true, "http://127.0.0.1:1", "0xabc", 80002);
        OnChainVerificationService.Result result = service.verify("BATCH-1", null, 0, null);
        assertThat(result.outcome()).isEqualTo(OnChainVerificationService.Outcome.MISMATCH);
    }
}
