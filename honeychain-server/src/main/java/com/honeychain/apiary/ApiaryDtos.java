package com.honeychain.apiary;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class ApiaryDtos {
    private ApiaryDtos() {}

    public record Apiary(
            UUID id,
            String name,
            String description,
            String location,
            String address,
            String city,
            String state,
            String country,
            BigDecimal latitude,
            BigDecimal longitude,
            UUID createdBy,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record UpsertRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 2000) String description,
            @Size(max = 255) String location,
            @Size(max = 255) String address,
            @Size(max = 120) String city,
            @Size(max = 120) String state,
            @Size(max = 120) String country,
            BigDecimal latitude,
            BigDecimal longitude
    ) {}
}
