package com.lolance.memeservice.controller;

import com.lolance.memeservice.dto.IngestedMemeDto;
import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.service.MemeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/memes/ingest")
@RequiredArgsConstructor
public class MemeIngestionController {

    private final MemeService memeService;

    @PostMapping
    public ResponseEntity<MemeResponse> ingestMeme(@Valid @RequestBody IngestedMemeDto request) {
        MemeResponse ingested = memeService.ingestMeme(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ingested);
    }
}
