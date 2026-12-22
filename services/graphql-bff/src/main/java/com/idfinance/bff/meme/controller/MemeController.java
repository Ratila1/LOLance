package com.idfinance.bff.meme.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.dto.position.PositionDto;
import com.idfinance.bff.meme.dto.meme.CreateMemeRequest;
import com.idfinance.bff.meme.dto.meme.MemeDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import com.idfinance.bff.meme.service.MemeService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.stereotype.Controller;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.dataloader.DataLoader;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class MemeController {

    private final MemeService memeService;

    @QueryMapping
    public PageDto<MemeDto> memes(
            @Argument Set<String> tags,
            @Argument int page,
            @Argument int size,
            @Argument String sort
    ) {
        return memeService.getMemes(tags, page, size, sort);
    }

    @QueryMapping
    public PageDto<MemeDto> searchMemes(
            @Argument String q,
            @Argument Set<String> tags,
            @Argument String from,
            @Argument String to,
            @Argument int page,
            @Argument int size,
            @Argument String sort
    ) {
        return memeService.searchMemes(q, tags, from, to, page, size, sort);
    }

    @QueryMapping
    public MemeDto meme(@Argument String idOrTicker) {
        return memeService.getMemeByIdOrTicker(idOrTicker);
    }

    @QueryMapping
    public List<MemeDto> memesBatch(@Argument List<String> tickers) {
        return memeService.getMemesBatch(tickers);
    }

    @SchemaMapping(typeName = "Instrument", field = "meme")
    public CompletableFuture<MemeDto> instrumentMeme(
            InstrumentDto instrument,
            DataLoader<String, MemeDto> memeLoader
    ) {
        return memeLoader.load(instrument.ticker());
    }

    @SchemaMapping(typeName = "Position", field = "meme")
    public CompletableFuture<MemeDto> positionMeme(
            PositionDto position,
            DataLoader<String, MemeDto> memeLoader
    ) {
        return memeLoader.load(position.ticker());
    }

    @MutationMapping
    public MemeDto createMeme(
            @ContextValue(name = "adminToken", required = false) String adminToken,
            @ContextValue(name = "internalToken", required = false) String internalToken,
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument CreateMemeRequest input
    ) {
        return memeService.createMeme(adminToken, internalToken, safeAuth(auth), input);
    }

    @MutationMapping
    public boolean archiveMeme(
            @ContextValue(name = "adminToken", required = false) String adminToken,
            @ContextValue(name = "internalToken", required = false) String internalToken,
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument UUID id
    ) {
        return memeService.archiveMeme(adminToken, internalToken, safeAuth(auth), id);
    }

    @MutationMapping
    public int syncStarterMemes(
            @ContextValue(name = "adminToken", required = false) String adminToken
    ) {
        return memeService.syncStarterMemes(adminToken);
    }

    @MutationMapping
    public boolean delistMeme(
            @ContextValue(name = "adminToken", required = false) String adminToken,
            @Argument String idOrTicker
    ) {
        return memeService.delistMeme(adminToken, idOrTicker);
    }
}
