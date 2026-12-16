package com.lolance.memeservice.integration.starter;

import com.lolance.memeservice.model.enums.MemeSource;

import java.util.Set;
import java.util.UUID;

public record StarterMemeRow(
    UUID id,
    String ticker,
    String title,
    String description,
    Set<String> tags,
    String contentType,
    byte[] imageData,
    String phash,
    MemeSource source
) {
}
