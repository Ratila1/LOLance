package com.idfinance.bff.meme.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import com.idfinance.bff.meme.service.MemeReactionService;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.stereotype.Controller;

import java.util.UUID;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
public class MemeReactionController {

    private final MemeReactionService memeReactionService;

    public MemeReactionController(MemeReactionService memeReactionService) {
        this.memeReactionService = memeReactionService;
    }

    @MutationMapping
    public MemeAnalyticsDto recordMemeReactions(
            @ContextValue(name = "internalToken", required = false) String internalToken,
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument UUID id,
            @Argument MemeReactionRequest input
    ) {
        return memeReactionService.recordReactions(safeAuth(auth), internalToken, id, input);
    }

    @MutationMapping
    public boolean publishMemeReaction(
            @ContextValue(name = "internalToken", required = false) String internalToken,
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String idOrTicker,
            @Argument SpecReactionRequest input
    ) {
        return memeReactionService.publishReaction(safeAuth(auth), internalToken, idOrTicker, input);
    }
}
