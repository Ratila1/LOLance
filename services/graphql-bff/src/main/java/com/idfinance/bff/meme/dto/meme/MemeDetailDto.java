package com.idfinance.bff.meme.dto.meme;

import java.util.List;

public record MemeDetailDto(
        MemeDto meme,
        List<ViralitySnapshotDto> history
) {
}
