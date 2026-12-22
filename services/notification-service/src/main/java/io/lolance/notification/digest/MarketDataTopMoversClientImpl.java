package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public class MarketDataTopMoversClientImpl implements MarketDataTopMoversClient {

    private static final int MAX_RETRIES = 2;

    private final RestClient restClient;

    public MarketDataTopMoversClientImpl(NotificationProperties props) {
        this(props, RestClient.builder());
    }

    public MarketDataTopMoversClientImpl(NotificationProperties props, RestClient.Builder restClientBuilder) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofSeconds(2));

        this.restClient = restClientBuilder.clone()
                .baseUrl(props.marketDataUrl())
                .requestFactory(factory)
                .build();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Mover> topMovers() {
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                var body = restClient.get()
                        .uri("/api/analytics/top-movers?window=1h&by=price&limit=3")
                        .retrieve()
                        .body(Map.class);

                if (body == null) return Collections.emptyList();

                var items = (List<Map<String, Object>>) body.get("items");
                if (items == null) return Collections.emptyList();

                return items.stream()
                        .map(item -> {
                            Object pctObj = item.get("changePct") != null
                                    ? item.get("changePct")
                                    : item.get("priceChangePercent");
                            double pct = pctObj instanceof Number n ? n.doubleValue() : 0.0;
                            long lastPrice = item.get("lastPriceMinor") instanceof Number n ? n.longValue() : 0L;
                            return new Mover((String) item.get("ticker"), pct, lastPrice);
                        })
                        .toList();
            } catch (Exception e) {
                if (attempt < MAX_RETRIES) {
                    long baseMs = 200L * (1L << attempt);
                    long jitterMs = ThreadLocalRandom.current().nextLong(50, 150);
                    try {
                        Thread.sleep(baseMs + jitterMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return Collections.emptyList();
                    }
                }
            }
        }
        return Collections.emptyList();
    }
}
