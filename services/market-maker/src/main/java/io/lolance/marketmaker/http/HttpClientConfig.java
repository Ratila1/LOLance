package io.lolance.marketmaker.http;

import io.lolance.marketmaker.config.MarketMakerProperties;
import io.lolance.marketmaker.time.TimeSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Executors;

/**
 * One {@link HttpClient} for every outbound call, one {@link JsonMapper} for all JSON parsing and
 * one {@link RequestPacer} for the exchange rate limit, all created once at startup and shared.
 *
 * <p>The static factories exist so tests build exactly what production builds instead of a
 * hand-made copy with different timeouts.</p>
 */
@Configuration(proxyBeanMethods = false)
public class HttpClientConfig {

    @Bean
    HttpClient httpClient(MarketMakerProperties properties) {
        return newHttpClient(properties.connectTimeoutMs());
    }

    /**
     * The mapper is built here rather than injected: the service reads payloads produced by two other
     * services, so unknown fields must be tolerated by an explicit decision of this service instead
     * of by a library default that a future upgrade could flip. Boot's own {@code JsonMapper} bean is
     * left untouched for the web layer.
     */
    @Bean
    HttpTransport httpTransport(HttpClient httpClient) {
        return new HttpTransport(httpClient, newJsonMapper());
    }

    @Bean
    TimeSource timeSource() {
        return TimeSource.SYSTEM;
    }

    @Bean
    RequestPacer requestPacer(MarketMakerProperties properties, TimeSource timeSource) {
        return new RequestPacer(properties.maxRequestsPerSecond(), timeSource);
    }

    public static HttpClient newHttpClient(long connectTimeoutMs) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
    }

    public static JsonMapper newJsonMapper() {
        return JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
    }
}
