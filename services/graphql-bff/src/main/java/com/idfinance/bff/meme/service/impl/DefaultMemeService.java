package com.idfinance.bff.meme.service.impl;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.meme.dto.meme.CreateMemeRequest;
import com.idfinance.bff.meme.dto.meme.MemeDto;
import com.idfinance.bff.meme.dto.page.PageDto;
import com.idfinance.bff.meme.client.MemeClient;
import com.idfinance.bff.meme.service.MemeService;
import com.idfinance.bff.meme.validator.MemeRequestValidator;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DefaultMemeService implements MemeService {

    private final MemeClient memeClient;
    private final MemeRequestValidator validator;

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public PageDto<MemeDto> getMemes(Set<String> tags, int page, int size, String sort) {
        validator.validatePagination(page, size);
        validator.validateTags(tags);
        return memeClient.getMemes(tags, page, size, sort);
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public PageDto<MemeDto> searchMemes(String query, Set<String> tags, String from, String to,
                                        int page, int size, String sort) {
        validator.validatePagination(page, size);
        validator.validateTags(tags);
        validator.validateDateRange(from, to);
        return memeClient.searchMemes(query, tags, from, to, page, size, sort);
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public MemeDto getMemeByIdOrTicker(String idOrTicker) {
        validator.validateIdOrTicker(idOrTicker);
        return memeClient.getMemeByIdOrTicker(idOrTicker);
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public List<MemeDto> getMemesBatch(List<String> tickers) {
        List<String> normalized = validator.normalizeTickers(tickers);
        String joined = (normalized == null || normalized.isEmpty()) ? null : String.join(",", normalized);
        return memeClient.getMemesBatch(joined);
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    @Retry(name = "meme-service")
    public MemeDto getMeme(UUID id) {
        validator.validateId(id);
        return memeClient.getMeme(id);
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    public MemeDto createMeme(String adminToken, String internalToken, AuthContext auth, CreateMemeRequest request) {
        validator.validateCreateMeme(request);
        return memeClient.createMeme(
                adminToken,
                internalToken,
                auth.normalizedBearer(),
                auth.apiKey(),
                request
        );
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    public boolean archiveMeme(String adminToken, String internalToken, AuthContext auth, UUID id) {
        validator.validateId(id);
        memeClient.archiveMeme(
                adminToken,
                internalToken,
                auth.normalizedBearer(),
                auth.apiKey(),
                id
        );
        return true;
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    public int syncStarterMemes(String adminToken) {
        validator.validateAdminToken(adminToken);
        Map<String, Integer> result = memeClient.syncStarterMemes(adminToken);
        return result != null ? result.getOrDefault("imported", 0) : 0;
    }

    @Override
    @CircuitBreaker(name = "meme-service")
    public boolean delistMeme(String adminToken, String idOrTicker) {
        validator.validateAdminToken(adminToken);
        validator.validateIdOrTicker(idOrTicker);
        memeClient.delistMeme(adminToken, idOrTicker);
        return true;
    }
}
