package com.lolance.memeservice.repository;

import com.lolance.memeservice.model.Meme;
import com.lolance.memeservice.model.enums.MemeSource;
import com.lolance.memeservice.model.enums.MemeStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemeRepository extends JpaRepository<Meme, UUID>, JpaSpecificationExecutor<Meme> {

    @EntityGraph(attributePaths = "tags")
    Page<Meme> findByStatus(MemeStatus status, Pageable pageable);

    @EntityGraph(attributePaths = "tags")
    Page<Meme> findDistinctByStatusAndTags_NameIn(MemeStatus status, Collection<String> tagNames, Pageable pageable);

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

    List<Meme> findAllByStatus(MemeStatus status);
}
