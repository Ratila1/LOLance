package io.lolance.notification.api.dto;

import java.util.UUID;

public record SubscriptionResponse(
        UUID id,
        String type,
        String ticker,
        Long thresholdMinor,
        boolean oneShot,
        boolean active
) {}