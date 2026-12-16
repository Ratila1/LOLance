package io.lolance.notification.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;

@Component
public class DlqSizeGauge {

    public DlqSizeGauge(MeterRegistry registry, DSLContext dsl) {
        Gauge.builder("notification_dlq_size", dsl, ctx ->
                ctx.fetchCount(SENT_NOTIFICATIONS, SENT_NOTIFICATIONS.STATUS.eq("FAILED_PERMANENT")))
        .description("Current number of notifications in DLQ")
        .register(registry);
    }
}