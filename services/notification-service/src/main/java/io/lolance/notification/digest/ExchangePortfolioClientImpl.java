package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class ExchangePortfolioClientImpl implements ExchangePortfolioClient {

    private static final int MAX_RETRIES = 2;
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(10);

    private final RestClient restClient;

    public ExchangePortfolioClientImpl(NotificationProperties props) {
        this(props, RestClient.builder());
    }

    public ExchangePortfolioClientImpl(NotificationProperties props, RestClient.Builder restClientBuilder) {
        var digest = props.digest();
        Duration connectTimeout = resolveTimeout(
                digest != null ? digest.portfolioConnectTimeout() : null,
                DEFAULT_CONNECT_TIMEOUT
        );
        Duration readTimeout = resolveTimeout(
                digest != null ? digest.portfolioReadTimeout() : null,
                DEFAULT_READ_TIMEOUT
        );

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);

        this.restClient = restClientBuilder.clone()
                .baseUrl(props.exchangeUrl())
                .defaultHeader("X-Internal-Token", props.internalToken())
                .requestFactory(factory)
                .build();
    }

    @Override
    public Map<UUID, PortfolioSnapshot> portfolios() {
        Exception lastError = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                Object body = restClient.get()
                        .uri("/internal/reconcile/portfolios")
                        .retrieve()
                        .body(Object.class);

                return parseBody(body);
            } catch (Exception e) {
                lastError = e;
                if (attempt < MAX_RETRIES) {
                    sleepBackoff(attempt);
                }
            }
        }
        throw new RuntimeException("Failed to fetch portfolios from exchange", lastError);
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, PortfolioSnapshot> parseBody(Object body) {
        if (body == null) {
            return Map.of();
        }
        Map<UUID, PortfolioSnapshot> result = new HashMap<>();

        if (body instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> raw)) continue;
                var entry = (Map<String, Object>) raw;
                UUID playerId = UUID.fromString(String.valueOf(entry.get("playerId")));
                long balanceMinor = numberOrZero(entry.get("balanceMinor"));
                Map<String, Position> positions = parsePositions(entry.get("positions"));
                result.put(playerId, new PortfolioSnapshot(balanceMinor, positions));
            }
            return result;
        }

        if (body instanceof Map<?, ?> mapBody) {
            var portfoliosObj = mapBody.get("portfolios");
            if (portfoliosObj instanceof Map<?, ?> portfoliosMap) {
                for (var entry : portfoliosMap.entrySet()) {
                    UUID playerId = UUID.fromString(String.valueOf(entry.getKey()));
                    var portfolioData = (Map<String, Object>) entry.getValue();
                    long balanceMinor = numberOrZero(portfolioData.get("balanceMinor"));
                    Map<String, Position> positions = parsePositions(portfolioData.get("positions"));
                    result.put(playerId, new PortfolioSnapshot(balanceMinor, positions));
                }
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Position> parsePositions(Object rawPositions) {
        if (rawPositions instanceof List<?> posList) {
            Map<String, Position> positions = new HashMap<>();
            for (Object item : posList) {
                if (!(item instanceof Map<?, ?> raw)) continue;
                var posData = (Map<String, Object>) raw;
                Object tickerObj = posData.get("ticker");
                if (tickerObj == null) continue;
                String ticker = String.valueOf(tickerObj);
                long quantity = numberOrZero(posData.get("quantity"));
                long reservedQuantity = numberOrZero(posData.get("reservedQuantity"));
                long avgPriceMinor = numberOrZero(posData.get("avgPriceMinor"));
                positions.put(ticker, new Position(quantity, reservedQuantity, avgPriceMinor));
            }
            return positions;
        }
        if (!(rawPositions instanceof Map<?, ?> posMap)) {
            return Map.of();
        }
        Map<String, Position> positions = new HashMap<>();
        for (var posEntry : posMap.entrySet()) {
            var posData = (Map<String, Object>) posEntry.getValue();
            long quantity = numberOrZero(posData.get("quantity"));
            long reservedQuantity = numberOrZero(posData.get("reservedQuantity"));
            long avgPriceMinor = numberOrZero(posData.get("avgPriceMinor"));
            positions.put(String.valueOf(posEntry.getKey()), new Position(quantity, reservedQuantity, avgPriceMinor));
        }
        return positions;
    }

    private static Duration resolveTimeout(Duration configured, Duration fallback) {
        return configured != null && !configured.isZero() && !configured.isNegative() ? configured : fallback;
    }

    private static long numberOrZero(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }

    private static void sleepBackoff(int attempt) {
        long baseMs = 200L * (1L << attempt);
        long jitterMs = ThreadLocalRandom.current().nextLong(50, 150);
        try {
            Thread.sleep(baseMs + jitterMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
