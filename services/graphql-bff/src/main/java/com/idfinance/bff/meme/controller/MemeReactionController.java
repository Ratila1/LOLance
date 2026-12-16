package com.idfinance.bff.meme.controller;

import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import com.idfinance.bff.meme.service.MemeReactionService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.stereotype.Controller;

import java.util.UUID;

@Controller
@RequiredArgsConstructor
public class MemeReactionController {

    private final MemeReactionService memeReactionService;

    @MutationMapping
    public MemeAnalyticsDto recordMemeReactions(
            @ContextValue(name = "internalToken", required = false) String internalToken,
            @Argument UUID id,
            @Argument MemeReactionRequest input
    ) {
        return memeReactionService.recordReactions(internalToken, id, input);
    }

    @MutationMapping
    public boolean publishMemeReaction(
            @ContextValue(name = "internalToken", required = false) String internalToken,
            @Argument String idOrTicker,
            @Argument SpecReactionRequest input
    ) {
        return memeReactionService.publishReaction(internalToken, idOrTicker, input);
    }
}
