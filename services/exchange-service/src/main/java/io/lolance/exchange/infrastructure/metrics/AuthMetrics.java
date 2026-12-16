package io.lolance.exchange.infrastructure.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Counts rejected authentications. Only real 401 outcomes are recorded (from the
 * security entry point), so a request that carries both an invalid API key and a
 * valid JWT is not counted as a failure.
 */
@Component
public class AuthMetrics {
    public static final String NO_KEY = "no_key";
    public static final String BAD_KEY = "bad_key";
    public static final String REVOKED = "revoked";
    public static final String EXPIRED_TOKEN = "expired_token";

    private static final String METRIC = "security_auth_failures_total";

    private final Map<String, Counter> counters = new LinkedHashMap<>();

    public AuthMetrics(MeterRegistry meterRegistry) {
        register(meterRegistry, NO_KEY);
        register(meterRegistry, BAD_KEY);
        register(meterRegistry, REVOKED);
        register(meterRegistry, EXPIRED_TOKEN);
    }

    private void register(MeterRegistry meterRegistry, String reason) {
        counters.put(reason, Counter.builder(METRIC)
                .description("Rejected authentication attempts by reason")
                .tag("reason", reason)
                .register(meterRegistry));
    }

    public void recordFailure(String reason) {
        counters.getOrDefault(reason, counters.get(NO_KEY)).increment();
    }
}
