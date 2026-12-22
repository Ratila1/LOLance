package com.idfinance.bff.meme.validator;

import com.idfinance.bff.core.domain.ReactionType;
import com.idfinance.bff.meme.dto.meme.CreateMemeRequest;
import com.idfinance.bff.meme.dto.meme.MemeReactionRequest;
import com.idfinance.bff.meme.dto.meme.SpecReactionRequest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MemeRequestValidatorTest {

    private final MemeRequestValidator validator = new MemeRequestValidator();

    @Test
    void paginationAcceptsBoundsAndRejectsOutOfRange() {
        validator.validatePagination(0, 1);
        validator.validatePagination(0, MemeRequestValidator.MAX_PAGE_SIZE);

        assertThatThrownBy(() -> validator.validatePagination(-1, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("page");
        assertThatThrownBy(() -> validator.validatePagination(0, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("size");
        assertThatThrownBy(() -> validator.validatePagination(0, MemeRequestValidator.MAX_PAGE_SIZE + 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("size");
    }

    @Test
    void tagsRejectBlankAndTooLongValues() {
        validator.validateTags(null);
        validator.validateTags(Set.of("funny", "cats"));

        assertThatThrownBy(() -> validator.validateTags(Set.of(" ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tag");
        assertThatThrownBy(() -> validator.validateTags(Set.of("x".repeat(65))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tag");
    }

    @Test
    void dateRangeAcceptsIsoDateTimesAndRejectsMalformedValues() {
        validator.validateDateRange(null, null);
        validator.validateDateRange("2026-01-01T00:00:00Z", "2026-01-02T03:04:05+02:00");

        assertThatThrownBy(() -> validator.validateDateRange("not-a-date", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("from");
        assertThatThrownBy(() -> validator.validateDateRange(null, " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("to");
    }

    @Test
    void createMemeRejectsNegativeFileSizeAndValidatesTags() {
        CreateMemeRequest valid = new CreateMemeRequest(
                "STONKS", "Title", null, "img/path", "image/png", 0L, Set.of("funny"));
        validator.validateCreateMeme(valid);

        CreateMemeRequest negativeSize = new CreateMemeRequest(
                "STONKS", "Title", null, "img/path", "image/png", -1L, null);
        assertThatThrownBy(() -> validator.validateCreateMeme(negativeSize))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fileSizeBytes");

        CreateMemeRequest blankTag = new CreateMemeRequest(
                "STONKS", "Title", null, "img/path", "image/png", null, Set.of(" "));
        assertThatThrownBy(() -> validator.validateCreateMeme(blankTag))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tag");
    }

    @Test
    void specReactionValidatesOptionalSourceLength() {
        validator.validateSpecReaction(new SpecReactionRequest(ReactionType.LIKE, 1, null));
        validator.validateSpecReaction(new SpecReactionRequest(ReactionType.LIKE, 1, "x".repeat(255)));

        assertThatThrownBy(() -> validator.validateSpecReaction(
                new SpecReactionRequest(ReactionType.LIKE, 1, "x".repeat(256))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("source");
    }

    @Test
    void reactionsTreatNullCountsAsZero() {
        MemeReactionRequest request = new MemeReactionRequest(null, null, null);

        assertThat(request.views()).isZero();
        assertThat(request.likes()).isZero();
        assertThat(request.reposts()).isZero();
        validator.validateReactions(request);
    }

    @Test
    void newsTickerValidatesTrimAndLength() {
        validator.validateNewsTicker(null);
        validator.validateNewsTicker(" STONKS ");
        validator.validateNewsTicker("x".repeat(64));

        assertThatThrownBy(() -> validator.validateNewsTicker(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> validator.validateNewsTicker("x".repeat(65)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
    }

    @Test
    void normalizeTickersTrimsDeduplicatesAndRejectsInvalidElements() {
        assertThat(validator.normalizeTickers(List.of(" STONKS ", "DOGE", "STONKS")))
                .containsExactly("STONKS", "DOGE");
        assertThatThrownBy(() -> validator.normalizeTickers(Arrays.asList("STONKS", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
        assertThatThrownBy(() -> validator.normalizeTickers(List.of("ST ONKS")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ticker");
    }
}
