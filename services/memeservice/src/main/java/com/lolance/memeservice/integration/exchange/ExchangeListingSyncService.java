package com.lolance.memeservice.integration.exchange;

import com.lolance.memeservice.dto.MemeResponse;
import com.lolance.memeservice.event.MemeListed;
import com.lolance.memeservice.mapper.MemeMapper;
import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.enums.MemeStatus;
import com.lolance.memeservice.repository.MemeRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reconciles active memes in memeservice with listed instruments on exchange-service.
 * Re-publishes {@link MemeListed} events for any active meme missing from the exchange
 * (e.g. if exchange-service or Kafka was unavailable during initial meme import).
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "meme.kafka", name = "enabled", havingValue = "true")
public class ExchangeListingSyncService {

    private static final ParameterizedTypeReference<List<ExchangeInstrumentRef>> INSTRUMENT_LIST_TYPE =
        new ParameterizedTypeReference<>() {};

    private final MemeRepository memeRepository;
    private final MemeMapper memeMapper;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final RestClient exchangeClient;
    private final long initialPriceMinor;
    private final boolean syncEnabled;
    private final MemeListingPolicy listingPolicy;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public ExchangeListingSyncService(
        MemeRepository memeRepository,
        MemeMapper memeMapper,
        ApplicationEventPublisher applicationEventPublisher,
        @Value("${lolance.security.api-key.exchange-url:http://exchange:8081}") String exchangeUrl,
        @Value("${meme.listing.initial-price-minor:1000}") long initialPriceMinor,
        @Value("${meme.listing.sync-enabled:true}") boolean syncEnabled,
        MemeListingPolicy listingPolicy,
        PlatformTransactionManager transactionManager
    ) {
        this(
            memeRepository,
            memeMapper,
            applicationEventPublisher,
            buildClient(exchangeUrl),
            initialPriceMinor,
            syncEnabled,
            listingPolicy,
            transactionManager
        );
    }

    ExchangeListingSyncService(
        MemeRepository memeRepository,
        MemeMapper memeMapper,
        ApplicationEventPublisher applicationEventPublisher,
        RestClient exchangeClient,
        long initialPriceMinor,
        boolean syncEnabled
    ) {
        this(
            memeRepository,
            memeMapper,
            applicationEventPublisher,
            exchangeClient,
            initialPriceMinor,
            syncEnabled,
            MemeListingPolicy.allowAll(),
            null
        );
    }

    ExchangeListingSyncService(
        MemeRepository memeRepository,
        MemeMapper memeMapper,
        ApplicationEventPublisher applicationEventPublisher,
        RestClient exchangeClient,
        long initialPriceMinor,
        boolean syncEnabled,
        MemeListingPolicy listingPolicy
    ) {
        this(
            memeRepository,
            memeMapper,
            applicationEventPublisher,
            exchangeClient,
            initialPriceMinor,
            syncEnabled,
            listingPolicy,
            null
        );
    }

    ExchangeListingSyncService(
        MemeRepository memeRepository,
        MemeMapper memeMapper,
        ApplicationEventPublisher applicationEventPublisher,
        RestClient exchangeClient,
        long initialPriceMinor,
        boolean syncEnabled,
        MemeListingPolicy listingPolicy,
        PlatformTransactionManager transactionManager
    ) {
        this.memeRepository = memeRepository;
        this.memeMapper = memeMapper;
        this.applicationEventPublisher = applicationEventPublisher;
        this.exchangeClient = exchangeClient;
        this.initialPriceMinor = initialPriceMinor;
        this.syncEnabled = syncEnabled;
        this.listingPolicy = listingPolicy != null ? listingPolicy : MemeListingPolicy.allowAll();
        this.transactionTemplate = transactionManager != null ? new TransactionTemplate(transactionManager) : null;
    }

    private static RestClient buildClient(String exchangeUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder()
            .baseUrl(exchangeUrl)
            .requestFactory(factory)
            .build();
    }

    @Scheduled(
        initialDelayString = "${meme.listing.sync-initial-delay-ms:5000}",
        fixedDelayString = "${meme.listing.sync-delay-ms:30000}"
    )
    public void scheduledSync() {
        if (!syncEnabled) {
            return;
        }
        syncMissingListings();
    }

    public int syncMissingListings() {
        // Fetch exchange instruments outside any DB transaction so HTTP I/O never holds a HikariCP connection.
        Set<String> listedTickers = fetchExchangeTickers();
        if (listedTickers == null) {
            return 0;
        }

        int published = transactionTemplate != null
            ? safeUnbox(transactionTemplate.execute(status -> publishMissing(listedTickers)))
            : publishMissing(listedTickers);

        if (published > 0) {
            log.info("Re-published {} MemeListed events missing on exchange-service", published);
        }
        return published;
    }

    private int publishMissing(Set<String> listedTickers) {
        List<Meme> activeMemes = memeRepository.findAllWithTagsByStatus(MemeStatus.ACTIVE);
        if (activeMemes.isEmpty()) {
            return 0;
        }

        int published = 0;
        for (Meme meme : activeMemes) {
            if (!listingPolicy.isEligible(meme)) {
                continue;
            }
            String ticker = meme.getTicker().trim().toUpperCase(Locale.ROOT);
            if (listedTickers.contains(ticker)) {
                continue;
            }
            MemeResponse response = memeMapper.toResponse(meme);
            listingPolicy.publishListed(response, applicationEventPublisher, initialPriceMinor);
            published++;
        }
        return published;
    }

    private static int safeUnbox(Integer value) {
        return value != null ? value : 0;
    }

    private Set<String> fetchExchangeTickers() {
        try {
            List<ExchangeInstrumentRef> instruments = exchangeClient.get()
                .uri("/api/instruments")
                .retrieve()
                .body(INSTRUMENT_LIST_TYPE);
            if (instruments == null) {
                return Set.of();
            }
            return instruments.stream()
                .map(ExchangeInstrumentRef::ticker)
                .filter(t -> t != null && !t.isBlank())
                .map(t -> t.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toSet());
        } catch (RestClientException ex) {
            log.debug("Could not fetch instruments from exchange-service for listing sync: {}", ex.getMessage());
            return null;
        }
    }

    record ExchangeInstrumentRef(String ticker) {
    }
}
