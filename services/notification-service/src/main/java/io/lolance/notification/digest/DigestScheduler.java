package io.lolance.notification.digest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DigestScheduler {

    private static final Logger log = LoggerFactory.getLogger(DigestScheduler.class);

    private final DigestEnqueuer enqueuer;
    private final DigestClock clock;

    public DigestScheduler(DigestEnqueuer enqueuer, DigestClock clock) {
        this.enqueuer = enqueuer;
        this.clock = clock;
    }

    @Scheduled(cron = "${notification.digest.enqueue-cron:0 55 18 * * *}", zone = "${notification.digest.zone:Europe/Minsk}")
    public void enqueueDailyDigest() {
        String digestDay = clock.digestDay();
        log.info("Enqueueing daily digest for day: {}", digestDay);
        int count = enqueuer.enqueueScheduled(digestDay);
        log.info("Enqueued {} digest notifications for {}", count, digestDay);
    }
}