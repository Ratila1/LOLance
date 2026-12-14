package com.lolance.memeservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateMemeCommentRequest(
    @NotBlank @Size(max = 64) String author,
    @NotBlank @Size(max = 2000) String text
) {
}
