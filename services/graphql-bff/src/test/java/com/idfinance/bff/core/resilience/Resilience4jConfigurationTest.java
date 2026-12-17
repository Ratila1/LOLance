package com.idfinance.bff.core.resilience;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.spring6.circuitbreaker.configure.CircuitBreakerAspect;
import io.github.resilience4j.spring6.retry.configure.RetryAspect;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
class Resilience4jConfigurationTest {

    private static final List<String> INSTANCE_NAMES = List.of(
            "exchange-service", "meme-service", "market-data-service");

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @Autowired
    private RetryRegistry retryRegistry;

    @Autowired
    private CircuitBreakerAspect circuitBreakerAspect;

    @Autowired
    private RetryAspect retryAspect;

    @Test
    void aspectOrderPlacesCircuitBreakerOutsideRetry() {
        assertThat(circuitBreakerAspect.getOrder()).isEqualTo(0);
        assertThat(retryAspect.getOrder()).isEqualTo(1);
    }

    @Test
    void testProfileBindsFastCircuitBreakerConfigurationForBothInstances() {
        for (String instanceName : INSTANCE_NAMES) {
            CircuitBreaker breaker = circuitBreakerRegistry.circuitBreaker(instanceName);
            CircuitBreakerConfig config = breaker.getCircuitBreakerConfig();

            assertThat(config.getSlidingWindowSize()).as(instanceName + " sliding window").isEqualTo(4);
            assertThat(config.getMinimumNumberOfCalls()).as(instanceName + " min calls").isEqualTo(4);
            assertThat(config.getFailureRateThreshold()).as(instanceName + " failure rate").isEqualTo(50f);
            assertThat(config.getWaitIntervalFunctionInOpenState().apply(1))
                    .as(instanceName + " open state wait").isEqualTo(50L);
            assertThat(config.getPermittedNumberOfCallsInHalfOpenState())
                    .as(instanceName + " half-open calls").isEqualTo(2);

            TransientUpstreamException transientEx = TransientUpstreamException.unavailable("trace", null);
            assertThat(config.getRecordExceptionPredicate().test(transientEx))
                    .as(instanceName + " records transient upstream failures").isTrue();
            assertThat(config.getIgnoreExceptionPredicate().test(transientEx))
                    .as(instanceName + " does not ignore transient upstream failures").isFalse();

            ExchangeApiException apiEx = new ExchangeApiException(
                    400, "BAD_REQUEST", "Bad request", "detail", null, HttpHeaders.EMPTY);
            assertThat(config.getIgnoreExceptionPredicate().test(apiEx)).isTrue();
            assertThat(config.getIgnoreExceptionPredicate().test(new IllegalArgumentException("bad"))).isTrue();
            assertThat(config.getIgnoreExceptionPredicate()
                    .test(new ConstraintViolationException(Set.of()))).isTrue();
            assertThat(config.getIgnoreExceptionPredicate()
                    .test(CallNotPermittedException.createCallNotPermittedException(breaker))).isTrue();
        }
    }

    @Test
    void testProfileBindsFastRetryConfigurationForBothInstances() {
        for (String instanceName : INSTANCE_NAMES) {
            RetryConfig config = retryRegistry.retry(instanceName).getRetryConfig();

            assertThat(config.getMaxAttempts()).as(instanceName + " max attempts").isEqualTo(2);
            assertThat(config.getIntervalBiFunction().apply(1, null))
                    .as(instanceName + " retry wait").isEqualTo(1L);
            assertThat(config.isFailAfterMaxAttempts())
                    .as(instanceName + " propagates final exception").isFalse();

            TransientUpstreamException transientEx = TransientUpstreamException.unavailable("trace", null);
            assertThat(config.getExceptionPredicate().test(transientEx))
                    .as(instanceName + " retries transient upstream failures").isTrue();
            assertThat(config.getExceptionPredicate().test(new ExchangeApiException(
                    400, "BAD_REQUEST", "Bad request", "detail", null, HttpHeaders.EMPTY)))
                    .as(instanceName + " ignores exchange API failures").isFalse();
            assertThat(config.getExceptionPredicate().test(new IllegalArgumentException("bad")))
                    .as(instanceName + " ignores illegal arguments").isFalse();
            assertThat(config.getExceptionPredicate().test(new ConstraintViolationException(Set.of())))
                    .as(instanceName + " ignores validation failures").isFalse();
        }
    }
}
