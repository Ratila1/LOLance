package io.lolance.notification.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateSubscriptionRequest(
        @NotBlank @Pattern(regexp = "^(PRICE_ABOVE|PRICE_BELOW|PRICE_CHANGE|MY_TRADES|NEWS|DAILY_DIGEST)$")
        String type,
        @Pattern(regexp = "^[A-Z0-9]{2,8}$")
        String ticker,
        Long thresholdMinor,
        Boolean oneShot
) {}