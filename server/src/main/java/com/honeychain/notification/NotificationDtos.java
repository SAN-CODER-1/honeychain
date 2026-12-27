package com.honeychain.notification;

import java.time.Instant;
import java.util.List;

/** Read models for the ownership-scoped notification feed. JSON keys use snake_case. */
public final class NotificationDtos {
    private NotificationDtos() {}

    public record NotificationItem(
            String id,
            String type,
            String severity,
            String title,
            String message,
            String actionUrl,
            Instant createdAt
    ) {}

    public record NotificationList(List<NotificationItem> notifications) {}
}
