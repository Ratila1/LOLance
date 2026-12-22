package com.idfinance.bff.meme.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.client.MemeReactionClient;
import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import com.idfinance.bff.meme.service.MemeReactionService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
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
    public MemeAnalyticsDto recordReactions(AuthContext auth, String internalToken, UUID id, MemeReactionRequest request) {
        validator.validateId(id);
        validator.validateReactions(request);
        return memeReactionClient.recordReactions(
                auth.normalizedBearer(),
                auth.apiKey(),
                internalToken,
                id,
                request
        );
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    public boolean publishReaction(AuthContext auth, String internalToken, String idOrTicker, SpecReactionRequest request) {
        validator.validateIdOrTicker(idOrTicker);
        validator.validateSpecReaction(request);
        memeReactionClient.publishReaction(
                auth.normalizedBearer(),
                auth.apiKey(),
                internalToken,
                idOrTicker,
                request
        );
        return true;
    }
}
