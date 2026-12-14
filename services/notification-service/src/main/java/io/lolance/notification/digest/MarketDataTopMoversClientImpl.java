package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class MarketDataTopMoversClientImpl implements MarketDataTopMoversClient {

    private final RestClient restClient;

    public MarketDataTopMoversClientImpl(NotificationProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofSeconds(2));
        
        this.restClient = RestClient.builder()
                .baseUrl(props.bus().exchange()) // Should be MARKET_DATA_URL
                .requestFactory(factory)
                .build();
    }

    @Override
    public List<Mover> topMovers() {
        try {
            var response = restClient.get()
                    .uri("/api/analytics/top-movers?window=1h&by=price&limit=3")
                    .retrieve()
                    .toEntity(Map.class);

            var body = response.getBody();
            if (body == null) return Collections.emptyList();

            var items = (List<Map<String, Object>>) body.get("items");
            if (items == null) return Collections.emptyList();

            return items.stream()
                    .map(item -> new Mover(
                            (String) item.get("ticker"),
                            ((Number) item.get("priceChangePercent")).doubleValue(),
                            ((Number) item.get("lastPriceMinor")).longValue()
                    ))
                    .toList();
        } catch (Exception e) {
            // Return empty list on error - digest will skip top block
            return Collections.emptyList();
        }
    }
}