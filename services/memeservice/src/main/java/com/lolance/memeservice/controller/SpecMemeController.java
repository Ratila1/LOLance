package com.lolance.memeservice.controller;

import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.dto.NewsResponse;
import com.lolance.memeservice.dto.SpecReactionRequest;
import com.lolance.memeservice.integration.hypenews.HypeNewsSyncService;
import com.lolance.memeservice.integration.starter.StarterMemeLoader;
import com.lolance.memeservice.service.MemeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class SpecMemeController {

    private final MemeService memeService;
    private final HypeNewsSyncService hypeNewsSyncService;
    private final StarterMemeLoader starterMemeLoader;

    @GetMapping("/api/memes/{idOrTicker}")
    public MemeResponse getMemeByIdOrTicker(@PathVariable String idOrTicker) {
        return memeService.getMemeByIdOrTicker(idOrTicker);
    }

    @GetMapping("/api/memes/batch")
    public List<MemeResponse> getMemesBatch(@RequestParam(required = false) List<String> tickers) {
        return memeService.getMemesBatch(tickers);
    }

    @PostMapping("/api/memes/{idOrTicker}/reactions")
    public ResponseEntity<Void> publishReaction(
        @PathVariable String idOrTicker,
        @Valid @RequestBody SpecReactionRequest request
    ) {
        memeService.publishReactionEvent(idOrTicker, request);
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/api/news")
    public Page<NewsResponse> getNews(
        @RequestParam(required = false) String ticker,
        @PageableDefault(size = 20) Pageable pageable
    ) {
        return memeService.getNews(ticker, pageable);
    }

    @PostMapping("/admin/sync/news")
    public Map<String, Integer> syncNews() {
        return Map.of("synced", hypeNewsSyncService.syncNews());
    }

    @PostMapping("/admin/sync/starter")
    public Map<String, Integer> syncStarterMemes() {
        return Map.of("imported", starterMemeLoader.syncStarterMemes());
    }

    @PostMapping("/admin/memes/{idOrTicker}/delist")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delistMeme(@PathVariable String idOrTicker) {
        memeService.delistMeme(idOrTicker);
    }
}
