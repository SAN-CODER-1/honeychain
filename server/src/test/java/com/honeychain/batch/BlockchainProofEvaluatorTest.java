package com.honeychain.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class BlockchainProofEvaluatorTest {

    private static final String HASH = "a".repeat(64);

    @Test
    void noRecordIsNotAnchored() {
        var result = BlockchainProofEvaluator.evaluate(false, null, null, null, null, null, null, null, null);
        assertThat(result.status()).isEqualTo("not_anchored");
        assertThat(result.verified()).isFalse();
    }

    @Test
    void recordWithoutAnchorOrOutboxIsNotAnchored() {
        var result = BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, null, null, null, null, null);
        assertThat(result.status()).isEqualTo("not_anchored");
        assertThat(result.verified()).isFalse();
    }

    @Test
    void queuedAndProcessingOutboxArePending() {
        assertThat(BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, null, null, null, "pending", null).status())
                .isEqualTo("pending");
        assertThat(BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, null, null, null, "processing", null).status())
                .isEqualTo("pending");
    }

    @Test
    void submittedOutboxOrAnchorIsSubmitted() {
        assertThat(BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, null, null, null, "submitted", null).status())
                .isEqualTo("submitted");
        assertThat(BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, "submitted", null, null, "submitted", null).status())
                .isEqualTo("submitted");
    }

    @Test
    void failedOutboxOrAnchorIsFailedWithReason() {
        var outbox = BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, null, null, null, "failed", "rpc down");
        assertThat(outbox.status()).isEqualTo("failed");
        assertThat(outbox.verified()).isFalse();
        assertThat(outbox.reason()).isEqualTo("rpc down");

        var anchor = BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, "failed", null, "reverted", "failed", null);
        assertThat(anchor.status()).isEqualTo("failed");
        assertThat(anchor.reason()).isEqualTo("reverted");
    }

    @Test
    void failedAnchorDoesNotMaskRequeuedOutbox() {
        var pending = BlockchainProofEvaluator.evaluate(
                true, HASH, HASH, null, "failed", null, "Transaction reverted on-chain.", "pending", null);
        assertThat(pending.status()).isEqualTo("pending");
        assertThat(pending.verified()).isFalse();

        var processing = BlockchainProofEvaluator.evaluate(
                true, HASH, HASH, null, "failed", null, "Transaction reverted on-chain.", "processing", null);
        assertThat(processing.status()).isEqualTo("pending");

        var submitted = BlockchainProofEvaluator.evaluate(
                true, HASH, HASH, null, "failed", null, "Transaction reverted on-chain.", "submitted", null);
        assertThat(submitted.status()).isEqualTo("submitted");
    }

    @Test
    void failedAnchorFallsBackToOutboxErrorWhenAnchorErrorIsBlank() {
        var result = BlockchainProofEvaluator.evaluate(
                true, HASH, HASH, null, "failed", null, " ", "failed", "rpc down");
        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.reason()).isEqualTo("rpc down");
    }

    @Test
    void confirmedWithMatchingHashesAndVerifiedAtIsVerified() {
        var result = BlockchainProofEvaluator.evaluate(
                true, HASH, HASH, HASH, "confirmed", Instant.parse("2026-12-27T10:00:00Z"), null, "completed", null);
        assertThat(result.status()).isEqualTo("confirmed");
        assertThat(result.verified()).isTrue();
        assertThat(result.reason()).isNull();
    }

    @Test
    void confirmedWithoutVerifiedAtIsStillSubmitted() {
        var result = BlockchainProofEvaluator.evaluate(
                true, HASH, HASH, HASH, "confirmed", null, null, "completed", null);
        assertThat(result.status()).isEqualTo("submitted");
        assertThat(result.verified()).isFalse();
    }

    @Test
    void storedSnapshotTamperingIsVerificationFailed() {
        var result = BlockchainProofEvaluator.evaluate(
                true, HASH, "b".repeat(64), HASH, "confirmed", Instant.now(), null, "completed", null);
        assertThat(result.status()).isEqualTo("verification_failed");
        assertThat(result.verified()).isFalse();
        assertThat(result.reason()).contains("Stored snapshot");
    }

    @Test
    void changedBatchDataAfterAnchoringIsMismatch() {
        var result = BlockchainProofEvaluator.evaluate(
                true, HASH, HASH, "c".repeat(64), "confirmed", Instant.now(), null, "completed", null);
        assertThat(result.status()).isEqualTo("mismatch");
        assertThat(result.verified()).isFalse();
        assertThat(result.reason()).contains("changed after");
    }

    @Test
    void completedOutboxWithoutAnchorIsVerificationFailed() {
        var result = BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, null, null, null, "completed", null);
        assertThat(result.status()).isEqualTo("verification_failed");
        assertThat(result.verified()).isFalse();
    }

    @Test
    void longErrorMessagesAreTruncated() {
        String longMessage = "x".repeat(900);
        var result = BlockchainProofEvaluator.evaluate(true, HASH, HASH, null, null, null, null, "failed", longMessage);
        assertThat(result.reason()).hasSize(500);
    }
}
