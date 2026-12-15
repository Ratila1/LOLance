package com.lolance.memeservice.repository;

import com.lolance.memeservice.model.MemeViralitySnapshot;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemeViralitySnapshotRepository extends JpaRepository<MemeViralitySnapshot, Long> {

    List<MemeViralitySnapshot> findByMemeIdOrderByRecordedAtDesc(UUID memeId, Pageable pageable);

    Optional<MemeViralitySnapshot> findTopByMemeIdOrderByRecordedAtDesc(UUID memeId);
}
