package com.lolance.memeservice.repository;

import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemeRepository extends JpaRepository<Meme, UUID>, JpaSpecificationExecutor<Meme> {

    record MemeReactionRef(UUID id, String ticker, MemeStatus status) {
    }

    Page<Meme> findByStatus(MemeStatus status, Pageable pageable);

    Page<Meme> findDistinctByStatusAndTags_NameIn(MemeStatus status, Collection<String> tagNames, Pageable pageable);

    @EntityGraph(attributePaths = "tags")
    List<Meme> findWithTagsByIdIn(Collection<UUID> ids);

    @EntityGraph(attributePaths = "tags")
    Optional<Meme> findWithTagsById(UUID id);

    @EntityGraph(attributePaths = "tags")
    Optional<Meme> findWithTagsByTicker(String ticker);

    @EntityGraph(attributePaths = "tags")
    List<Meme> findWithTagsByTickerIn(Collection<String> tickers);

    Optional<Meme> findFirstByExternalIdOrderByCreatedAtDesc(String externalId);

    Optional<Meme> findByTicker(String ticker);

    boolean existsBySourceAndSourceChannelAndExternalId(MemeSource source, String sourceChannel, String externalId);

    boolean existsByPhash(String phash);

    @Query("SELECT m.phash FROM Meme m WHERE m.phash IS NOT NULL AND m.phash <> ''")
    List<String> findAllPhashes();

    @EntityGraph(attributePaths = "tags")
    List<Meme> findAllWithTagsByStatus(MemeStatus status);

    List<Meme> findAllByStatus(MemeStatus status);

    @Query("SELECT new com.lolance.memeservice.repository.MemeRepository$MemeReactionRef(m.id, m.ticker, m.status) FROM Meme m WHERE m.id = :id")
    Optional<MemeReactionRef> findReactionRefById(@Param("id") UUID id);

    @Query("SELECT new com.lolance.memeservice.repository.MemeRepository$MemeReactionRef(m.id, m.ticker, m.status) FROM Meme m WHERE m.ticker = :ticker")
    Optional<MemeReactionRef> findReactionRefByTicker(@Param("ticker") String ticker);

    @Modifying
    @Query("""
        UPDATE Meme m
        SET m.viewsCount = m.viewsCount + :views,
            m.likesCount = m.likesCount + :likes,
            m.repostsCount = m.repostsCount + :reposts,
            m.viralityScore = LEAST(99.9, ROUND((m.viralityScore + LEAST(2.5, :boost * GREATEST(0.0, 100.0 - m.viralityScore) / 100.0)) * 100.0) / 100.0),
            m.trendPhase = CASE WHEN (m.viralityScore + LEAST(2.5, :boost * GREATEST(0.0, 100.0 - m.viralityScore) / 100.0)) > 82.0 THEN com.lolance.memeservice.model.enums.TrendPhase.PEAK ELSE com.lolance.memeservice.model.enums.TrendPhase.RISING END,
            m.forecastScore = LEAST(99.9, ROUND((LEAST(99.9, m.viralityScore + LEAST(2.5, :boost * GREATEST(0.0, 100.0 - m.viralityScore) / 100.0)) + :forecastBoost) * 100.0) / 100.0),
            m.forecastDirection = com.lolance.memeservice.model.enums.ForecastDirection.UP,
            m.updatedAt = :now
        WHERE m.id = :id AND m.status = com.lolance.memeservice.model.enums.MemeStatus.ACTIVE
        """)
    int applyReactionDelta(
        @Param("id") UUID id,
        @Param("views") long views,
        @Param("likes") long likes,
        @Param("reposts") long reposts,
        @Param("boost") double boost,
        @Param("forecastBoost") double forecastBoost,
        @Param("now") Instant now
    );
}
