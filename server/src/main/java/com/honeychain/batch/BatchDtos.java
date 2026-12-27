package com.honeychain.batch;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class BatchDtos {
    private BatchDtos() {}

    public record BatchSummary(
            UUID id,
            String batchCode,
            UUID publicId,
            String status,
            BigDecimal totalQuantityKg,
            Instant createdAt,
            Instant updatedAt,
            boolean isSample,
            UUID sourceHiveId,
            String sourceHiveCode,
            LocalDate harvestDate,
            String qualityStatus,
            String blockchainStatus,
            String qrStatus
    ) {}

    public record BatchList(List<BatchSummary> batches) {}

    public record BatchHarvest(
            String harvestCode,
            String hiveCode,
            LocalDate harvestDate,
            BigDecimal quantityKg
    ) {}

    public record BatchEvent(
            String eventType,
            String description,
            String source,
            Instant occurredAt
    ) {}

    public record BatchQuality(
            List<Map<String, Object>> screenings,
            List<Map<String, Object>> tests
    ) {}

    public record BatchBlockchain(
            String status,
            String dataHash,
            String hashAlgorithm,
            Integer snapshotVersion,
            boolean verified,
            String network,
            String contractAddress,
            String transactionHash,
            Long blockNumber,
            Integer confirmations,
            Instant submittedAt,
            Instant verifiedAt,
            String errorMessage,
            String reason
    ) {}

    public record BatchDetail(
            UUID id,
            String batchCode,
            UUID publicId,
            String status,
            BigDecimal totalQuantityKg,
            Instant createdAt,
            Instant updatedAt,
            boolean isSample,
            UUID sourceHiveId,
            String sourceHiveCode,
            LocalDate harvestDate,
            String qualityStatus,
            String blockchainStatus,
            String qrStatus,
            List<BatchHarvest> harvests,
            List<BatchEvent> events,
            BatchQuality quality,
            BatchBlockchain blockchain
    ) {}
}
