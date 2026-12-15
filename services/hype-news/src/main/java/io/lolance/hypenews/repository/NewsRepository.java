package io.lolance.hypenews.repository;

import io.lolance.hypenews.model.News;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;
import java.util.List;

@Repository
public interface NewsRepository extends JpaRepository<News, UUID> {

    List<News> findByPositionGreaterThanOrderByPositionAsc(long afterPosition, Limit limit);
}
