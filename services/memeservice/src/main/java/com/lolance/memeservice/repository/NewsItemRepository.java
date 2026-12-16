package com.lolance.memeservice.repository;

import com.lolance.memeservice.model.NewsItem;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface NewsItemRepository extends JpaRepository<NewsItem, UUID> {

    Page<NewsItem> findAllByOrderByPublishedAtDesc(Pageable pageable);

    Page<NewsItem> findByTickerOrderByPublishedAtDesc(String ticker, Pageable pageable);
}
