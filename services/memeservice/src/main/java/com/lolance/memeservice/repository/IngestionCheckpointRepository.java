package com.lolance.memeservice.repository;

import com.lolance.memeservice.model.IngestionCheckpoint;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IngestionCheckpointRepository extends JpaRepository<IngestionCheckpoint, String> {
}
