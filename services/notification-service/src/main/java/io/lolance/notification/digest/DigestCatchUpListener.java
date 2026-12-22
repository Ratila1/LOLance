package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class DigestCatchUpListener {

    private static final Logger log = LoggerFactory.getLogger(DigestCatchUpListener.class);

    private final DigestEnqueuer enqueuer;
    private final DigestClock clock;

    public DigestCatchUpListener(DigestEnqueuer enqueuer, DigestClock clock) {
        this.enqueuer = enqueuer;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (clock.isInCatchUpWindow()) {
            String digestDay = clock.digestDay();
            log.info("Application started in catch-up window, enqueueing digest for: {}", digestDay);
            int count = enqueuer.enqueueScheduled(digestDay);
            log.info("Catch-up: enqueued {} digest notifications for {}", count, digestDay);
        } else {
            log.debug("Application started outside catch-up window, no catch-up needed");
        }
    }
}