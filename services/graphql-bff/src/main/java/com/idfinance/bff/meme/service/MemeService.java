package com.idfinance.bff.meme.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.CreateMemeRequest;
import com.idfinance.bff.meme.dto.meme.MemeDto;
import com.idfinance.bff.meme.dto.page.PageDto;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface MemeService {
    PageDto<MemeDto> getMemes(Set<String> tags, int page, int size, String sort);

    PageDto<MemeDto> searchMemes(String query, Set<String> tags, String from, String to,
                                 int page, int size, String sort);

    MemeDto getMemeByIdOrTicker(String idOrTicker);

    List<MemeDto> getMemesBatch(List<String> tickers);

    MemeDto getMeme(UUID id);

    MemeDto createMeme(String adminToken, String internalToken, AuthContext auth, CreateMemeRequest request);

    boolean archiveMeme(String adminToken, String internalToken, AuthContext auth, UUID id);

    int syncStarterMemes(String adminToken);

    boolean delistMeme(String adminToken, String idOrTicker);
}
