package io.lolance.notification.config;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.tracing.Tracer;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class RestClientConfig {

    @Bean
    public RestClientCustomizer restClientCustomizer() {
        return RestClient.builder()
                .requestFactory(requestFactory -> {
                    // Custom request factory if needed
                });
    }

    @Bean
    public ObservationFilter telegramTokenMaskingFilter() {
        return context -> {
            if (context.getName().startsWith("http.client")) {
                var uri = context.getRequiredAttribute("http.request.uri");
                if (uri != null && uri.contains("/bot")) {
                    // Mask the token in the URI
                    String maskedUri = uri.replaceAll("/bot[^/]+/", "/bot***/");
                    return ObservationFilter.Matched.masked(context)
                            .withAttribute("http.request.uri", maskedUri);
                }
            }
            return ObservationFilter.Matched.matched(context);
        };
    }
}