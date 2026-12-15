package io.lolance.hypenews.api.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record NewsLatencyConfig(@NotNull @PositiveOrZero Long latencyMs) {}
