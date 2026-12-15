package com.lolance.memeservice.repository;

import com.lolance.memeservice.model.MemeComment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface MemeCommentRepository extends JpaRepository<MemeComment, Long> {

    Page<MemeComment> findByMemeIdOrderByCreatedAtDesc(UUID memeId, Pageable pageable);
}
