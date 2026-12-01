package com.honeychain.user;

import java.time.Instant;
import java.util.UUID;

public final class UserDtos {
    private UserDtos() {}

    public record Profile(
            UUID id,
            String email,
            String fullName,
            String phone,
            String avatarUrl,
            String role,
            Instant createdAt,
            Instant updatedAt
    ) {}
}
