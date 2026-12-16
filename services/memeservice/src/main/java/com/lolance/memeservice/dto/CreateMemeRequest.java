package com.lolance.memeservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Set;

public record CreateMemeRequest(
    @NotBlank @Size(max = 16) String ticker,
    @NotBlank @Size(max = 255) String title,
    String description,
    @NotBlank @Size(max = 512) String imagePath,
    @NotBlank @Size(max = 64) String contentType,
    Long fileSizeBytes,
    Set<@NotBlank @Size(max = 64) String> tags
) {
}
