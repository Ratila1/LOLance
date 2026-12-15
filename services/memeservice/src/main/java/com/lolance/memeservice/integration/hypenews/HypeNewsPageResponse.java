package com.lolance.memeservice.integration.hypenews;

import java.util.List;

public record HypeNewsPageResponse(
    List<HypeNewsItemDto> items,
    String nextCursor
) {
}
