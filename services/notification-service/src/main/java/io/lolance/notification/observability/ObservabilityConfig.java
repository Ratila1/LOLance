package io.lolance.notification.observability;

import io.micrometer.common.KeyValue;
import io.micrometer.common.KeyValues;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ObservabilityConfig {

    @Bean
    public FilterRegistrationBean<MdcFilter> mdcFilter() {
        var registration = new FilterRegistrationBean<MdcFilter>();
        registration.setFilter(new MdcFilter());
        registration.addUrlPatterns("/*");
        registration.setOrder(SecurityFilterProperties.DEFAULT_FILTER_ORDER - 10);
        return registration;
    }

    @Bean
    public LogMasker logMasker() {
        return new LogMasker();
    }

    @Bean
    public ObservationFilter telegramTokenMaskingObservationFilter(LogMasker logMasker) {
        return context -> {
            maskKeyValues(context.getLowCardinalityKeyValues(), context, true, logMasker);
            maskKeyValues(context.getHighCardinalityKeyValues(), context, false, logMasker);
            return context;
        };
    }

    private static void maskKeyValues(KeyValues keyValues,
                                      Observation.Context context,
                                      boolean lowCardinality,
                                      LogMasker logMasker) {
        for (KeyValue kv : keyValues) {
            String value = kv.getValue();
            if (value != null && value.contains("/bot")) {
                String masked = logMasker.mask(value);
                if (!masked.equals(value)) {
                    if (lowCardinality) {
                        context.addLowCardinalityKeyValue(KeyValue.of(kv.getKey(), masked));
                    } else {
                        context.addHighCardinalityKeyValue(KeyValue.of(kv.getKey(), masked));
                    }
                }
            }
        }
    }
}