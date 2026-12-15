package io.lolance.hypenews.api.dto;

public record GetNewsRequest(
        String after,
        int limit
) {}
