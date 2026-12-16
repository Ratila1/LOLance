package com.idfinance.bff.meme.validator;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.meme.dto.meme.CreateMemeRequest;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
public class MemeRequestValidator {

    public static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_BATCH_TICKERS = 100;
    private static final int MAX_TICKER_LENGTH = 16;
    private static final int MAX_NEWS_TICKER_LENGTH = 64;
    private static final int MAX_REACTION_SOURCE_LENGTH = 255;

    public void validateId(UUID id) {
        if (id == null) {
            throw new IllegalArgumentException("id is required");
        }
    }

    public void validateIdOrTicker(String idOrTicker) {
        if (isBlank(idOrTicker)) {
            throw new IllegalArgumentException("idOrTicker is required");
        }
    }

    public void validateAdminToken(String adminToken) {
        if (isBlank(adminToken)) {
            throw new ExchangeApiException(
                    401,
                    "UNAUTHORIZED",
                    "Admin token is required",
                    null,
                    null,
                    null
            );
        }
    }

    public void validatePagination(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be greater than or equal to 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    public void validateHistoryLimit(int historyLimit) {
        if (historyLimit < 1 || historyLimit > 200) {
            throw new IllegalArgumentException("historyLimit must be between 1 and 200");
        }
    }

    public void validateViralityLimit(int limit) {
        if (limit < 1 || limit > 500) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
    }

    public void validateCreateMeme(CreateMemeRequest input) {
        if (input == null) {
            throw new IllegalArgumentException("input is required");
        }
        requireText(input.ticker(), "ticker", MAX_TICKER_LENGTH);
        requireText(input.title(), "title", 255);
        requireText(input.imagePath(), "imagePath", 512);
        requireText(input.contentType(), "contentType", 64);
        if (input.fileSizeBytes() != null && input.fileSizeBytes() < 0) {
            throw new IllegalArgumentException("fileSizeBytes must be greater than or equal to 0");
        }
        validateTags(input.tags());
    }

    public void validateReactions(MemeReactionRequest input) {
        if (input == null) {
            throw new IllegalArgumentException("input is required");
        }
        if (input.views() == null || input.likes() == null || input.reposts() == null) {
            throw new IllegalArgumentException("reaction counts are required");
        }
        if (input.views() < 0 || input.likes() < 0 || input.reposts() < 0) {
            throw new IllegalArgumentException("reaction counts must be greater than or equal to 0");
        }
    }

    public void validateSpecReaction(SpecReactionRequest input) {
        if (input == null) {
            throw new IllegalArgumentException("input is required");
        }
        if (input.type() == null) {
            throw new IllegalArgumentException("type is required");
        }
        if (input.count() < 1 || input.count() > 100_000) {
            throw new IllegalArgumentException("count must be between 1 and 100000");
        }
        if (input.source() != null && input.source().length() > MAX_REACTION_SOURCE_LENGTH) {
            throw new IllegalArgumentException(
                    "source length must not exceed " + MAX_REACTION_SOURCE_LENGTH
            );
        }
    }

    public void validateTags(Set<String> tags) {
        if (tags == null) {
            return;
        }
        for (String tag : tags) {
            requireText(tag, "tag", 64);
        }
    }

    public void validateDateRange(String from, String to) {
        validateDateTime(from, "from");
        validateDateTime(to, "to");
    }

    public void validateNewsTicker(String ticker) {
        if (ticker == null) {
            return;
        }
        String trimmed = ticker.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("ticker must not be blank");
        }
        if (trimmed.length() > MAX_NEWS_TICKER_LENGTH) {
            throw new IllegalArgumentException(
                    "ticker length must not exceed " + MAX_NEWS_TICKER_LENGTH
            );
        }
    }

    public void validateTickers(List<String> tickers) {
        normalizeTickers(tickers);
    }

    public List<String> normalizeTickers(List<String> tickers) {
        if (tickers == null) {
            return null;
        }
        if (tickers.size() > MAX_BATCH_TICKERS) {
            throw new IllegalArgumentException(
                    "tickers batch size must not exceed " + MAX_BATCH_TICKERS
            );
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String ticker : tickers) {
            if (isBlank(ticker)) {
                throw new IllegalArgumentException("ticker must not be blank");
            }
            String trimmed = ticker.trim();
            if (trimmed.length() > MAX_TICKER_LENGTH) {
                throw new IllegalArgumentException(
                        "ticker length must not exceed " + MAX_TICKER_LENGTH
                );
            }
            if (trimmed.indexOf(',') >= 0 || trimmed.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("ticker contains invalid characters");
            }
            normalized.add(trimmed);
        }
        return List.copyOf(normalized);
    }

    private void validateDateTime(String value, String field) {
        if (value == null) {
            return;
        }
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must be a valid ISO-8601 date-time");
        }
        try {
            Instant.parse(value);
        } catch (DateTimeParseException instantError) {
            try {
                OffsetDateTime.parse(value);
            } catch (DateTimeParseException offsetError) {
                throw new IllegalArgumentException(
                        field + " must be a valid ISO-8601 date-time"
                );
            }
        }
    }

    private void requireText(String value, String field, int maxLength) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(field + " is required");
        }
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(field + " length must not exceed " + maxLength);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
