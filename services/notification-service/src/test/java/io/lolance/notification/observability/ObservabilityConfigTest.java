package io.lolance.notification.observability;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ObservabilityConfigTest {

    @Test
    void observationFilterMasksBotTokensInLowAndHighCardinalityKeyValues() {
        var config = new ObservabilityConfig();
        var filter = config.telegramTokenMaskingObservationFilter(new LogMasker());
        var context = new Observation.Context();
        context.addLowCardinalityKeyValue(KeyValue.of("http.url", "https://api.telegram.org/bot123456:SECRET/sendMessage"));
        context.addHighCardinalityKeyValue(KeyValue.of("uri", "/bot987654%3ASECRET_TOKEN"));

        filter.map(context);

        assertThat(context.getLowCardinalityKeyValue("http.url").getValue())
                .isEqualTo("https://api.telegram.org/bot***/sendMessage");
        assertThat(context.getHighCardinalityKeyValue("uri").getValue())
                .isEqualTo("/bot***");
    }
}
