package com.idfinance.bff.meme.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.MemeAnalyticsDto;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;

import java.util.UUID;

public interface MemeReactionService {
    MemeAnalyticsDto recordReactions(AuthContext auth, String internalToken, UUID id, MemeReactionRequest request);

    boolean publishReaction(AuthContext auth, String internalToken, String idOrTicker, SpecReactionRequest request);
}
