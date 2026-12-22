package com.idfinance.bff.core.resilience;

import com.idfinance.bff.exchange.service.impl.DefaultAuthService;
import com.idfinance.bff.exchange.service.impl.DefaultInstrumentService;
import com.idfinance.bff.exchange.service.impl.DefaultOrderService;
import com.idfinance.bff.exchange.service.impl.DefaultPlayerService;
import com.idfinance.bff.exchange.service.impl.DefaultPortfolioService;
import com.idfinance.bff.exchange.service.impl.DefaultQuoteService;
import com.idfinance.bff.exchange.service.impl.DefaultTradesService;
import com.idfinance.bff.market_data.service.impl.DefaultCandleService;
import com.idfinance.bff.market_data.service.impl.DefaultHypeService;
import com.idfinance.bff.market_data.service.impl.DefaultLeaderboardService;
import com.idfinance.bff.market_data.service.impl.DefaultMarketQuoteService;
import com.idfinance.bff.market_data.service.impl.DefaultMarketSeriesService;
import com.idfinance.bff.market_data.service.impl.DefaultMoversService;
import com.idfinance.bff.meme.service.impl.DefaultMemeAnalyticsService;
import com.idfinance.bff.meme.service.impl.DefaultMemeReactionService;
import com.idfinance.bff.meme.service.impl.DefaultMemeService;
import com.idfinance.bff.meme.service.impl.DefaultNewsService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceResilienceAnnotationCoverageTest {

    private static final String EXCHANGE_SERVICE = "exchange-service";
    private static final String MEME_SERVICE = "meme-service";
    private static final String MARKET_DATA_SERVICE = "market-data-service";

    private static final Map<Class<?>, String> HTTP_CALLING_SERVICES = new LinkedHashMap<>();
    private static final Map<Class<?>, Set<String>> RETRY_METHODS = new LinkedHashMap<>();

    static {
        HTTP_CALLING_SERVICES.put(DefaultInstrumentService.class, EXCHANGE_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultAuthService.class, EXCHANGE_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultOrderService.class, EXCHANGE_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultPlayerService.class, EXCHANGE_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultPortfolioService.class, EXCHANGE_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultQuoteService.class, EXCHANGE_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultTradesService.class, EXCHANGE_SERVICE);

        HTTP_CALLING_SERVICES.put(DefaultMemeService.class, MEME_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultMemeAnalyticsService.class, MEME_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultMemeReactionService.class, MEME_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultNewsService.class, MEME_SERVICE);

        HTTP_CALLING_SERVICES.put(DefaultMarketQuoteService.class, MARKET_DATA_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultMarketSeriesService.class, MARKET_DATA_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultCandleService.class, MARKET_DATA_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultHypeService.class, MARKET_DATA_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultMoversService.class, MARKET_DATA_SERVICE);
        HTTP_CALLING_SERVICES.put(DefaultLeaderboardService.class, MARKET_DATA_SERVICE);

        retry(DefaultInstrumentService.class, "getInstruments", "getInstrumentsPage", "getInstrument");
        retry(DefaultOrderService.class, "getOrderBook", "placeOrder", "getMyOrders", "getOrder");
        retry(DefaultPlayerService.class, "getMe");
        retry(DefaultPortfolioService.class, "getPortfolio", "reconcilePortfolios");
        retry(DefaultQuoteService.class, "getQuotes");
        retry(DefaultTradesService.class, "getTrades");

        retry(DefaultMemeService.class, "getMemes", "searchMemes", "getMemeByIdOrTicker", "getMemesBatch", "getMeme");
        retry(DefaultMemeAnalyticsService.class, "getMemeDetail", "getMemeAnalytics", "getViralityHistory");
        retry(DefaultNewsService.class, "getNews");

        retry(DefaultMarketQuoteService.class, "getQuotes", "getQuoteSeries");
        retry(DefaultMarketSeriesService.class, "getSeries", "getSeriesBatch");
        retry(DefaultCandleService.class, "getCandles");
        retry(DefaultHypeService.class, "getHype", "getHypeBatch", "getHypeSeries");
        retry(DefaultMoversService.class, "getTopMovers");
        retry(DefaultLeaderboardService.class, "getLeaderboard");
    }

    private static void retry(Class<?> serviceClass, String... methods) {
        RETRY_METHODS.put(serviceClass, Set.of(methods));
    }

    @Test
    void everyPublicServiceMethodHasCircuitBreakerAndSafeRetryPolicy() {
        HTTP_CALLING_SERVICES.forEach((serviceClass, expectedInstanceName) -> {
            List<Method> publicMethods = publicDeclaredMethods(serviceClass);
            assertThat(publicMethods)
                    .as("%s should declare public service methods", serviceClass.getSimpleName())
                    .isNotEmpty();

            Set<String> expectedRetryMethods = RETRY_METHODS.getOrDefault(serviceClass, Set.of());
            for (Method method : publicMethods) {
                String description = serviceClass.getSimpleName() + "." + method.getName();

                CircuitBreaker circuitBreaker = method.getAnnotation(CircuitBreaker.class);
                assertThat(circuitBreaker)
                        .as("%s must be annotated with @CircuitBreaker", description)
                        .isNotNull();
                assertThat(circuitBreaker.name())
                        .as("%s @CircuitBreaker instance name", description)
                        .isEqualTo(expectedInstanceName);
                assertThat(circuitBreaker.fallbackMethod())
                        .as("%s @CircuitBreaker must not declare a fallbackMethod", description)
                        .isEmpty();

                Retry retry = method.getAnnotation(Retry.class);
                if (expectedRetryMethods.contains(method.getName())) {
                    assertThat(retry)
                            .as("%s must be annotated with @Retry", description)
                            .isNotNull();
                    assertThat(retry.name())
                            .as("%s @Retry instance name", description)
                            .isEqualTo(expectedInstanceName);
                    assertThat(retry.fallbackMethod())
                            .as("%s @Retry must not declare a fallbackMethod", description)
                            .isEmpty();
                } else {
                    assertThat(retry)
                            .as("%s must not be retried: mutation or non-idempotent operation", description)
                            .isNull();
                }
            }
        });
    }

    @Test
    void noLegacyCarReadClientOrBulkheadAnnotationsRemain() {
        HTTP_CALLING_SERVICES.keySet().forEach(serviceClass ->
                publicDeclaredMethods(serviceClass).forEach(method -> {
                    String description = serviceClass.getSimpleName() + "." + method.getName();

                    CircuitBreaker circuitBreaker = method.getAnnotation(CircuitBreaker.class);
                    if (circuitBreaker != null) {
                        assertThat(circuitBreaker.name())
                                .as("%s must not use legacy car-read-client instance", description)
                                .isNotEqualTo("car-read-client");
                    }

                    Retry retry = method.getAnnotation(Retry.class);
                    if (retry != null) {
                        assertThat(retry.name())
                                .as("%s must not use legacy car-read-client instance", description)
                                .isNotEqualTo("car-read-client");
                    }

                    for (Annotation annotation : method.getAnnotations()) {
                        assertThat(annotation.annotationType().getSimpleName())
                                .as("%s must not be annotated with @Bulkhead", description)
                                .isNotEqualTo("Bulkhead");
                    }
                }));
    }

    private static List<Method> publicDeclaredMethods(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .filter(method -> !method.isSynthetic())
                .toList();
    }
}
