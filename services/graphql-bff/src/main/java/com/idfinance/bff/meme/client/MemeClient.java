package com.idfinance.bff.meme.client;

import com.idfinance.bff.meme.dto.meme.CreateMemeRequest;
import com.idfinance.bff.meme.dto.meme.MemeDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@HttpExchange
public interface MemeClient {

    @GetExchange("/api/memes/{idOrTicker}")
    MemeDto getMemeByIdOrTicker(@PathVariable("idOrTicker") String idOrTicker);

    @GetExchange("/api/memes/batch")
    List<MemeDto> getMemesBatch(
            @RequestParam(value = "tickers", required = false) String tickers
    );

    @GetExchange("/api/v1/memes")
    PageDto<MemeDto> getMemes(
            @RequestParam(value = "tags", required = false) Set<String> tags,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "sort", required = false) String sort
    );

    @PostExchange("/api/v1/memes")
    MemeDto createMeme(
            @RequestHeader(value = "X-Admin-Token", required = false) String adminToken,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestBody CreateMemeRequest request
    );

    @GetExchange("/api/v1/memes/search")
    PageDto<MemeDto> searchMemes(
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "tags", required = false) Set<String> tags,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "sort", required = false) String sort
    );

    @GetExchange("/api/v1/memes/{id}")
    MemeDto getMeme(@PathVariable("id") UUID id);

    @DeleteExchange("/api/v1/memes/{id}")
    ResponseEntity<Void> archiveMeme(
            @RequestHeader(value = "X-Admin-Token", required = false) String adminToken,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("id") UUID id
    );

    @PostExchange("/admin/sync/starter")
    Map<String, Integer> syncStarterMemes(
            @RequestHeader(value = "X-Admin-Token", required = false) String adminToken
    );

    @PostExchange("/admin/memes/{idOrTicker}/delist")
    ResponseEntity<Void> delistMeme(
            @RequestHeader(value = "X-Admin-Token", required = false) String adminToken,
            @PathVariable("idOrTicker") String idOrTicker
    );
}
