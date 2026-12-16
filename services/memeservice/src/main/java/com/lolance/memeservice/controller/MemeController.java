package com.lolance.memeservice.controller;

import com.lolance.memeservice.dto.CreateMemeCommentRequest;
import com.lolance.memeservice.dto.CreateMemeRequest;
import com.lolance.memeservice.dto.MemeAnalyticsResponse;
import com.lolance.memeservice.dto.MemeCommentResponse;
import com.lolance.memeservice.dto.MemeDetailResponse;
import com.lolance.memeservice.dto.MemeReactionRequest;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.dto.ViralitySnapshotResponse;
import com.lolance.memeservice.service.MemeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/memes")
@RequiredArgsConstructor
public class MemeController {

    private static final int MAX_HISTORY_LIMIT = 200;
    private static final int MAX_VIRALITY_LIMIT = 500;

    private final MemeService memeService;

    @GetMapping
    public Page<MemeResponse> getMemes(
        @RequestParam(required = false) Set<String> tags,
        @PageableDefault(size = 20, sort = "viralityScore", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return memeService.getMemes(tags, pageable);
    }

    @GetMapping("/search")
    public Page<MemeResponse> searchMemes(
        @RequestParam(required = false) String q,
        @RequestParam(required = false) Set<String> tags,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @PageableDefault(size = 20, sort = "viralityScore", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return memeService.searchMemes(q, tags, from, to, pageable);
    }

    @GetMapping("/{id}")
    public MemeResponse getMeme(@PathVariable UUID id) {
        return memeService.getMeme(id);
    }

    @GetMapping("/{id}/detail")
    public MemeDetailResponse getMemeDetail(
        @PathVariable UUID id,
        @RequestParam(defaultValue = "20") int historyLimit
    ) {
        validateLimit(historyLimit, "historyLimit", MAX_HISTORY_LIMIT);
        return memeService.getMemeDetail(id, historyLimit);
    }

    @GetMapping("/{id}/analytics")
    public MemeAnalyticsResponse getMemeAnalytics(
        @PathVariable UUID id,
        @RequestParam(defaultValue = "20") int historyLimit
    ) {
        validateLimit(historyLimit, "historyLimit", MAX_HISTORY_LIMIT);
        return memeService.getMemeAnalytics(id, historyLimit);
    }

    @GetMapping("/{id}/comments")
    public Page<MemeCommentResponse> getMemeComments(
        @PathVariable UUID id,
        @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return memeService.getMemeComments(id, pageable);
    }

    @PostMapping("/{id}/comments")
    public ResponseEntity<MemeCommentResponse> addMemeComment(
        @PathVariable UUID id,
        @Valid @RequestBody CreateMemeCommentRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(memeService.addMemeComment(id, request));
    }

    @PostMapping("/{id}/reactions")
    public MemeAnalyticsResponse recordReactions(
        @PathVariable UUID id,
        @Valid @RequestBody MemeReactionRequest request
    ) {
        return memeService.recordReactions(id, request);
    }

    @GetMapping("/{id}/virality")
    public List<ViralitySnapshotResponse> getViralityHistory(
        @PathVariable UUID id,
        @RequestParam(defaultValue = "50") int limit
    ) {
        validateLimit(limit, "limit", MAX_VIRALITY_LIMIT);
        return memeService.getViralityHistory(id, limit);
    }

    @GetMapping("/{id}/image")
    public ResponseEntity<Resource> getMemeImage(@PathVariable UUID id) {
        MemeService.MemeImageData imageData = memeService.getMemeImage(id);
        MediaType mediaType = resolveMediaType(imageData.contentType());
        return ResponseEntity.ok()
            .contentType(mediaType)
            .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
            .body(imageData.resource());
    }

    @PostMapping
    public ResponseEntity<MemeResponse> createMeme(@Valid @RequestBody CreateMemeRequest request) {
        MemeResponse created = memeService.createMeme(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archiveMeme(@PathVariable UUID id) {
        memeService.archiveMeme(id);
    }

    private static void validateLimit(int value, String paramName, int max) {
        if (value < 1 || value > max) {
            throw new IllegalArgumentException(paramName + " must be between 1 and " + max);
        }
    }

    private static MediaType resolveMediaType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
        try {
            return MediaType.parseMediaType(contentType);
        } catch (InvalidMediaTypeException ex) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }
}
