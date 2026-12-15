package io.lolance.hypenews.api.dto;

import io.lolance.hypenews.model.NewsType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;


public record CreateNewsRequest(
        String externalMemeId,
        @NotNull NewsType type,
        @NotBlank String description,
        @NotBlank String headline
) {
}
