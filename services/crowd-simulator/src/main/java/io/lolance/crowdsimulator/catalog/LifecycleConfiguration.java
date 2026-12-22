package io.lolance.crowdsimulator.catalog;

import org.springframework.context.annotation.Bean;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
class LifecycleConfiguration {
    /** Reports readiness only after the assigned Kafka partitions have been replayed. */
    @Bean
    HealthIndicator catalog(MemeRegistry registry) {
        return () -> registry.ready() ? Health.up().build() : Health.outOfService().build();
    }

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> lifecycleFactory(
            ConsumerFactory<String, String> consumerFactory, MemeRegistry registry) {
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(consumerFactory);
        factory.setBatchListener(true);
        var properties = factory.getContainerProperties();
        properties.setConsumerRebalanceListener(registry);
        properties.setIdleEventInterval(1000L);
        properties.setObservationEnabled(true);
        factory.setCommonErrorHandler(new DefaultErrorHandler(
                new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS)));
        return factory;
    }
}
