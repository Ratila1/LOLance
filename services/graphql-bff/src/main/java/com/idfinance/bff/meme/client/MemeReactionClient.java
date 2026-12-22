package com.idfinance.bff.meme.client;

import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.UUID;

@HttpExchange
public interface MemeReactionClient {

    @PostExchange("/api/memes/{idOrTicker}/reactions")
    ResponseEntity<Void> publishReaction(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @PathVariable("idOrTicker") String idOrTicker,
            @RequestBody SpecReactionRequest request
    );

    @PostExchange("/api/v1/memes/{id}/reactions")
    MemeAnalyticsDto recordReactions(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @PathVariable("id") UUID id,
            @RequestBody MemeReactionRequest request
    );
}
