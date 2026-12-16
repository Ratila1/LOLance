package com.lolance.memeservice.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "ingestion_checkpoints")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IngestionCheckpoint {

    @Id
    @Column(name = "source_key", nullable = false, length = 64)
    private String sourceKey;

    @Column(name = "last_external_id", length = 255)
    private String lastExternalId;

    @Column(name = "last_synced_at")
    private Instant lastSyncedAt;

    public IngestionCheckpoint(String sourceKey) {
        this.sourceKey = sourceKey;
    }

    public void advance(String lastExternalId, Instant syncedAt) {
        this.lastExternalId = lastExternalId;
        this.lastSyncedAt = syncedAt;
    }
}
