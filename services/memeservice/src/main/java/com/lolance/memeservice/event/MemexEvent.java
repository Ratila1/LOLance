package com.lolance.memeservice.event;

import java.time.Instant;
import java.util.UUID;

public interface MemexEvent {
    UUID eventId();

    Instant occurredAt();

    int schemaVersion();

    default String eventType() {
        return getClass().getSimpleName();
    }
}
