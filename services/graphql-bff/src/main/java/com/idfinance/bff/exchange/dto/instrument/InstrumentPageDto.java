package com.idfinance.bff.exchange.dto.instrument;

import java.util.List;

public record InstrumentPageDto(
        List<InstrumentDto> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
}