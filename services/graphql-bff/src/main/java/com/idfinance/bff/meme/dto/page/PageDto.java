package com.idfinance.bff.meme.dto.page;

import java.util.List;

public record PageDto<T>(
        List<T> content,
        long totalElements,
        int totalPages,
        int number,
        int size
) {
}
