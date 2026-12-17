package com.idfinance.bff.meme.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import com.idfinance.bff.meme.service.MemeReactionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.stereotype.Controller;

import java.util.UUID;

@Controller
public class MemeReactionController {

    private final MemeReactionService memeReactionService;
    private final String configuredInternalToken;

    public MemeReactionController(
            MemeReactionService memeReactionService,
            @Value("${INTERNAL_TOKEN:}") String configuredInternalToken
    ) {
        this.memeReactionService = memeReactionService;
        this.configuredInternalToken = configuredInternalToken;
    }

    @MutationMapping
    public MemeAnalyticsDto recordMemeReactions(
            @ContextValue(name = "internalToken", required = false) String internalToken,
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument UUID id,
            @Argument MemeReactionRequest input
    ) {
        String effectiveToken = resolveInternalToken(internalToken, auth);
        return memeReactionService.recordReactions(effectiveToken, id, input);
    }

    @MutationMapping
    public boolean publishMemeReaction(
            @ContextValue(name = "internalToken", required = false) String internalToken,
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String idOrTicker,
            @Argument SpecReactionRequest input
    ) {
        String effectiveToken = resolveInternalToken(internalToken, auth);
        return memeReactionService.publishReaction(effectiveToken, idOrTicker, input);
    }

    private String resolveInternalToken(String headerInternalToken, AuthContext auth) {
        if (headerInternalToken != null && !headerInternalToken.isBlank()) {
            return headerInternalToken;
        }
        if (hasUserAuth(auth) && configuredInternalToken != null && !configuredInternalToken.isBlank()) {
            return configuredInternalToken;
        }
        return headerInternalToken;
    }

    private static boolean hasUserAuth(AuthContext auth) {
        if (auth == null) {
            return false;
        }
        return auth.normalizedBearer() != null
                || (auth.apiKey() != null && !auth.apiKey().isBlank());
    }
}
