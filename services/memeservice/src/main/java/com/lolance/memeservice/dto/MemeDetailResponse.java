package com.lolance.memeservice.dto;

import java.util.List;

public record MemeDetailResponse(
    MemeResponse meme,
    List<ViralitySnapshotResponse> history
) {
}
