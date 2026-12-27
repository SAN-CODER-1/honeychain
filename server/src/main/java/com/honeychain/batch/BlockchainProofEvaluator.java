package com.honeychain.batch;

import java.time.Instant;
import java.util.Locale;

/**
 * Pure derivation of the user-facing blockchain proof state from stored
 * record, anchor, outbox, and freshly recomputed snapshot data. Keeping this
 * logic in one place ensures the owner-facing batch view and the public
 * verification page never mark a batch verified from DB status alone.
 */
public final class BlockchainProofEvaluator {

    private BlockchainProofEvaluator() {}

    public record ProofResult(String status, boolean verified, String reason) {}

    public static ProofResult evaluate(
            boolean hasRecord,
            String dataHash,
            String storedSnapshotHash,
            String currentSnapshotHash,
            String anchorStatus,
            Instant anchorVerifiedAt,
            String anchorError,
            String outboxStatus,
            String outboxError) {
        if (!hasRecord) {
            return new ProofResult("not_anchored", false, null);
        }

        String anchor = normalize(anchorStatus);
        String outbox = normalize(outboxStatus);
        if (anchor != null) {
            return switch (anchor) {
                case "failed" -> evaluateFailedAnchor(anchorError, outbox, outboxError);
                case "confirmed" -> evaluateConfirmed(
                        dataHash, storedSnapshotHash, currentSnapshotHash, anchorVerifiedAt);
                case "submitted" -> new ProofResult("submitted", false,
                        "Transaction submitted; waiting for on-chain confirmation.");
                case "pending" -> new ProofResult("pending", false, "Anchoring is queued.");
                default -> new ProofResult("pending", false, "Unknown anchor state.");
            };
        }

        if (outbox == null) {
            return new ProofResult("not_anchored", false, null);
        }
        return evaluateOutbox(outbox, outboxError);
    }

    /**
     * A historical failed anchor must not mask a newly requeued retry. While the
     * outbox is active again, report the retry state until the worker records a
     * new anchor attempt.
     */
    private static ProofResult evaluateFailedAnchor(String anchorError, String outbox, String outboxError) {
        if ("pending".equals(outbox) || "processing".equals(outbox)) {
            return new ProofResult("pending", false, "Anchoring is queued.");
        }
        if ("submitted".equals(outbox)) {
            return new ProofResult("submitted", false,
                    "Transaction submitted; waiting for on-chain confirmation.");
        }
        String message = anchorError != null && !anchorError.isBlank() ? anchorError : outboxError;
        return new ProofResult("failed", false, safeMessage(message, "Anchoring failed."));
    }

    private static ProofResult evaluateOutbox(String outbox, String outboxError) {
        return switch (outbox) {
            case "failed" -> new ProofResult("failed", false, safeMessage(outboxError, "Anchoring failed."));
            case "submitted" -> new ProofResult("submitted", false,
                    "Transaction submitted; waiting for on-chain confirmation.");
            case "processing", "pending" -> new ProofResult("pending", false, "Anchoring is queued.");
            case "completed" -> new ProofResult("verification_failed", false,
                    "Outbox completed without an anchor record.");
            default -> new ProofResult("pending", false, "A snapshot has been queued for anchoring.");
        };
    }

    private static ProofResult evaluateConfirmed(
            String dataHash,
            String storedSnapshotHash,
            String currentSnapshotHash,
            Instant anchorVerifiedAt) {
        if (dataHash == null || storedSnapshotHash == null || !storedSnapshotHash.equals(dataHash)) {
            return new ProofResult("verification_failed", false,
                    "Stored snapshot does not match the recorded fingerprint.");
        }
        if (anchorVerifiedAt == null) {
            return new ProofResult("submitted", false,
                    "On-chain verification has not been completed yet.");
        }
        if (currentSnapshotHash == null || !currentSnapshotHash.equals(dataHash)) {
            return new ProofResult("mismatch", false,
                    "Batch data changed after this snapshot was anchored. Re-anchor to create a new proof.");
        }
        return new ProofResult("confirmed", true, null);
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String safeMessage(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String trimmed = value.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }
}
