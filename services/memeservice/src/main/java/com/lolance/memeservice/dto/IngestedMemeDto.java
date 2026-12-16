package com.lolance.memeservice.dto;

import com.lolance.memeservice.model.enums.MemeSource;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.Set;

public record IngestedMemeDto(
    @NotBlank String externalId,
    @NotNull MemeSource source,
    @NotBlank String title,
    String description,
    String phash,
    @NotBlank String contentType,
    Long fileSizeBytes,
    @NotBlank String imageBase64,
    Set<String> tags
) {
}
