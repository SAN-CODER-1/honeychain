package com.honeychain.device;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class DeviceHistoryDtos {
    private DeviceHistoryDtos() {}

    public record DeviceEvent(
            UUID id,
            UUID deviceId,
            String deviceUid,
            UUID hiveId,
            String eventType,
            Instant eventTime,
            Instant recordedAt,
            String source,
            String severity,
            String message,
            Map<String, Object> metadata
    ) {}

    public record DeviceEventsResponse(List<DeviceEvent> events, int limit, int offset) {}
}
