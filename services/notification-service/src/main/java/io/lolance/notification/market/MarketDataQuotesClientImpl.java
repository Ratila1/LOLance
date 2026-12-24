package io.lolance.notification.market;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.lolance.notification.config.NotificationProperties;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;

public class MarketDataQuotesClientImpl implements MarketDataQuotesClient {

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(2);
    private static final ParameterizedTypeReference<List<QuotePayload>> QUOTES_LIST_TYPE =
            new ParameterizedTypeReference<>() {};

    private final RestClient restClient;

    public MarketDataQuotesClientImpl(NotificationProperties props) {
        this(props, RestClient.builder());
    }

    public MarketDataQuotesClientImpl(NotificationProperties props, RestClient.Builder restClientBuilder) {
        var marketPrice = props.marketPrice();
        Duration connectTimeout = resolveTimeout(
                marketPrice != null ? marketPrice.connectTimeout() : null,
                DEFAULT_CONNECT_TIMEOUT
        );
        Duration readTimeout = resolveTimeout(
                marketPrice != null ? marketPrice.readTimeout() : null,
                DEFAULT_READ_TIMEOUT
        );

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);

        this.restClient = restClientBuilder.clone()
                .baseUrl(props.marketDataUrl())
                .requestFactory(factory)
                .build();
    }

    @Override
    public List<MarketQuote> fetchQuotes() {
        List<QuotePayload> body = restClient.get()
                .uri("/api/quotes")
                .retrieve()
                .body(QUOTES_LIST_TYPE);

        if (body == null || body.isEmpty()) {
            return List.of();
        }

        return body.stream()
                .filter(q -> q != null && q.ticker() != null && !q.ticker().isBlank() && q.fairPriceMinor() > 0)
                .map(q -> new MarketQuote(q.ticker(), q.fairPriceMinor(), q.lastPriceMinor(), q.hasTrades()))
                .toList();
    }

    private static Duration resolveTimeout(Duration configured, Duration fallback) {
        return configured != null && !configured.isZero() && !configured.isNegative() ? configured : fallback;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record QuotePayload(
            String ticker,
            long fairPriceMinor,
            long lastPriceMinor,
            boolean hasTrades
    ) {}
}
