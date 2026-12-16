package com.idfinance.bff.meme.service;

import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;

import java.util.UUID;

public interface MemeReactionService {
    MemeAnalyticsDto recordReactions(String internalToken, UUID id, MemeReactionRequest request);

    boolean publishReaction(String internalToken, String idOrTicker, SpecReactionRequest request);
}
