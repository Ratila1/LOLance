package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class ExchangePortfolioClientImpl implements ExchangePortfolioClient {

    private final RestClient restClient;
    private final String internalToken;

    public ExchangePortfolioClientImpl(NotificationProperties props) {
        this.internalToken = props.bus().exchange(); // Reusing exchange URL from config
        
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofSeconds(2));
        
        this.restClient = RestClient.builder()
                .baseUrl(props.bus().exchange()) // This should be EXCHANGE_URL
                .defaultHeader("X-Internal-Token", internalToken)
                .requestFactory(factory)
                .build();
    }

    @Override
    public Map<UUID, PortfolioSnapshot> portfolios() {
        try {
            var response = restClient.get()
                    .uri("/internal/reconcile/portfolios")
                    .retrieve()
                    .toEntity(Map.class);

            var body = response.getBody();
            if (body == null) return new HashMap<>();

            // Parse the response - expected format:
            // { "portfolios": { "playerId": { "balanceMinor": ..., "positions": { "ticker": { "quantity": ..., "reservedQuantity": ..., "avgPriceMinor": ... } } } } }
            var portfoliosMap = (Map<String, Object>) body.get("portfolios");
            if (portfoliosMap == null) return new HashMap<>();

            Map<UUID, PortfolioSnapshot> result = new HashMap<>();
            for (var entry : portfoliosMap.entrySet()) {
                UUID playerId = UUID.fromString(entry.getKey());
                var portfolioData = (Map<String, Object>) entry.getValue();
                
                long balanceMinor = ((Number) portfolioData.get("balanceMinor")).longValue();
                
                Map<String, Position> positions = new HashMap<>();
                var positionsData = (Map<String, Object>) portfolioData.get("positions");
                if (positionsData != null) {
                    for (var posEntry : positionsData.entrySet()) {
                        var posData = (Map<String, Object>) posEntry.getValue();
                        long quantity = ((Number) posData.get("quantity")).longValue();
                        long reservedQuantity = ((Number) posData.get("reservedQuantity")).longValue();
                        long avgPriceMinor = ((Number) posData.get("avgPriceMinor")).longValue();
                        positions.put(posEntry.getKey(), new Position(quantity, reservedQuantity, avgPriceMinor));
                    }
                }
                
                result.put(playerId, new PortfolioSnapshot(balanceMinor, positions));
            }
            return result;
        } catch (Exception e) {
            throw new RuntimeException("Failed to fetch portfolios from exchange", e);
        }
    }
}