package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

@Component
public class DigestClock {

    private final Clock clock;
    private final ZoneId digestZone;
    private final LocalTime deliveryTime;

    public DigestClock(Clock clock, NotificationProperties props) {
        this.clock = clock;
        this.digestZone = props.digest().zone();
        this.deliveryTime = props.digest().deliveryTime();
    }

    public String digestDay() {
        return LocalDate.now(clock).atZone(digestZone).toLocalDate().toString();
    }

    public long expirationTo(LocalTime deliveryTime) {
        ZonedDateTime now = Instant.now(clock).atZone(digestZone);
        ZonedDateTime target = now.toLocalDate().atTime(deliveryTime).atZone(digestZone);
        
        if (!target.isAfter(now)) {
            target = target.plusDays(1);
        }
        
        long millis = ChronoUnit.MILLIS.between(now, target);
        return Math.max(1000, millis); // Minimum 1 second
    }

    public boolean isInCatchUpWindow() {
        ZonedDateTime now = Instant.now(clock).atZone(digestZone);
        ZonedDateTime deliveryToday = now.toLocalDate().atTime(deliveryTime).atZone(digestZone);
        ZonedDateTime windowStart = deliveryToday.minusMinutes(5);
        
        return !now.isBefore(windowStart) && now.isBefore(deliveryToday);
    }
}