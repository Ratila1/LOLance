package com.idfinance.bff.meme.service.impl;

import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import com.idfinance.bff.meme.client.MemeReactionClient;
import com.idfinance.bff.meme.service.MemeReactionService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DefaultMemeReactionService implements MemeReactionService {

    private final MemeReactionClient memeReactionClient;
    private final MemeRequestValidator validator;

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public MemeAnalyticsDto recordReactions(String internalToken, UUID id, MemeReactionRequest request) {
        validator.validateId(id);
        validator.validateReactions(request);
        return memeReactionClient.recordReactions(internalToken, id, request);
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public boolean publishReaction(String internalToken, String idOrTicker, SpecReactionRequest request) {
        validator.validateIdOrTicker(idOrTicker);
        validator.validateSpecReaction(request);
        memeReactionClient.publishReaction(internalToken, idOrTicker, request);
        return true;
    }
}
