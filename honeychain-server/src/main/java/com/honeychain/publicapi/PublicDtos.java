package com.honeychain.publicapi;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PublicDtos {
    private PublicDtos() {}

    public record PublicBatch(
            String batchCode,
            UUID publicId,
            String status,
            LocalDate harvestDate,
            BigDecimal quantityKg,
            PublicOrigin origin,
            List<PublicEvent> events,
            String blockchainStatus,
            boolean isSample
    ) {}

    public record PublicOrigin(
            String apiaryName,
            String hiveCode,
            String location
    ) {}

    public record PublicEvent(
            String eventType,
            String description,
            Instant occurredAt
    ) {}
}
