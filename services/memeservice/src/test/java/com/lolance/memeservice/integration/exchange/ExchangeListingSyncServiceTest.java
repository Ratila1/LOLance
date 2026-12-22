package com.lolance.memeservice.integration.exchange;

import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.event.MemeExchangePublishRequested;
import com.lolance.memeservice.mapper.MemeMapper;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.enums.ForecastDirection;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.model.enums.TrendPhase;
import com.lolance.memeservice.repository.MemeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ExchangeListingSyncServiceTest {

    @Test
    void publishesMemeListedOnlyForActiveMemesMissingOnExchange() {
        MemeRepository memeRepository = mock(MemeRepository.class);
        MemeMapper memeMapper = mock(MemeMapper.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        RestClient.Builder builder = RestClient.builder().baseUrl("http://exchange:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://exchange:8081/api/instruments"))
            .andRespond(withSuccess("[{\"ticker\":\"PIN-001\"}]", MediaType.APPLICATION_JSON));

        Meme listedMeme = meme("PIN-001");
        Meme missingMeme = meme("PIN-258");
        when(memeRepository.findAllWithTagsByStatus(MemeStatus.ACTIVE)).thenReturn(List.of(listedMeme, missingMeme));
        when(memeMapper.toResponse(missingMeme)).thenReturn(response(missingMeme));

        ExchangeListingSyncService service = new ExchangeListingSyncService(
            memeRepository, memeMapper, publisher, builder.build(), 1000L, true
        );

        int count = service.syncMissingListings();

        assertThat(count).isEqualTo(1);
        verify(publisher, times(1)).publishEvent(any(MemeExchangePublishRequested.class));
        server.verify();
    }

    @Test
    void returnsZeroWhenExchangeIsUnavailable() {
        MemeRepository memeRepository = mock(MemeRepository.class);
        MemeMapper memeMapper = mock(MemeMapper.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        RestClient.Builder builder = RestClient.builder().baseUrl("http://exchange:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://exchange:8081/api/instruments"))
            .andRespond(withServerError());

        when(memeRepository.findAllWithTagsByStatus(MemeStatus.ACTIVE)).thenReturn(List.of(meme("PIN-258")));

        ExchangeListingSyncService service = new ExchangeListingSyncService(
            memeRepository, memeMapper, publisher, builder.build(), 1000L, true
        );

        assertThat(service.syncMissingListings()).isZero();
        verify(publisher, times(0)).publishEvent(any());
        server.verify();
    }

    @Test
    void skipsMemesBelowListingThresholdDuringSync() {
        MemeRepository memeRepository = mock(MemeRepository.class);
        MemeMapper memeMapper = mock(MemeMapper.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        RestClient.Builder builder = RestClient.builder().baseUrl("http://exchange:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://exchange:8081/api/instruments"))
            .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        Meme belowThreshold = meme("LOW");
        belowThreshold.recordReactions(0L, 19_999L, 0L);
        Meme eligible = meme("HIGH");
        eligible.recordReactions(0L, 20_000L, 0L);

        when(memeRepository.findAllWithTagsByStatus(MemeStatus.ACTIVE)).thenReturn(List.of(belowThreshold, eligible));
        when(memeMapper.toResponse(eligible)).thenReturn(response(eligible));

        ExchangeListingSyncService service = new ExchangeListingSyncService(
            memeRepository,
            memeMapper,
            publisher,
            builder.build(),
            1000L,
            true,
            new MemeListingPolicy(20_000L, 0.0)
        );

        int count = service.syncMissingListings();

        assertThat(count).isEqualTo(1);
        verify(publisher, times(1)).publishEvent(any(MemeExchangePublishRequested.class));
        server.verify();
    }

    private static Meme meme(String ticker) {
        return Meme.builder()
            .ticker(ticker)
            .title("Meme " + ticker)
            .imagePath("img/" + ticker + ".webp")
            .contentType("image/webp")
            .fileSizeBytes(123L)
            .source(MemeSource.PINTEREST)
            .viralityScore(10.0)
            .trendPhase(TrendPhase.STABLE)
            .status(MemeStatus.ACTIVE)
            .build();
    }

    private static MemeResponse response(Meme meme) {
        return new MemeResponse(
            UUID.randomUUID(),
            meme.getTicker(),
            meme.getTitle(),
            meme.getDescription(),
            "/api/v1/memes/image",
            meme.getContentType(),
            meme.getFileSizeBytes(),
            meme.getSource(),
            meme.getSourceChannel(),
            meme.getViralityScore(),
            meme.getTrendPhase(),
            meme.getStatus(),
            0L,
            0L,
            0L,
            10.0,
            ForecastDirection.STABLE,
            Set.of("pinterest"),
            Instant.now(),
            Instant.now()
        );
    }
}
