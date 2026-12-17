package io.lolance.notification.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record CreateSubscriptionRequest(
        @NotBlank @Pattern(regexp = "^(PRICE_ABOVE|PRICE_BELOW|MY_TRADES|NEWS|DAILY_DIGEST)$")
        String type,
        @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]{0,6}[A-Z0-9]$")
        String ticker,
        Long thresholdMinor,
        Boolean oneShot
) {}
