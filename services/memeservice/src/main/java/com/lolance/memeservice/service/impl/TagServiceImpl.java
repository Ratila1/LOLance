package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.model.Tag;
import com.lolance.memeservice.repository.TagRepository;
import com.lolance.memeservice.service.TagService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TagServiceImpl implements TagService {

    private final TagRepository tagRepository;

    @Override
    @Transactional
    public Set<Tag> resolveTags(Set<String> rawTagNames) {
        if (rawTagNames == null || rawTagNames.isEmpty()) {
            return Set.of();
        }

        Set<String> normalized = rawTagNames.stream()
            .filter(name -> name != null && !name.isBlank())
            .map(name -> name.trim().toLowerCase(Locale.ROOT))
            .collect(Collectors.toSet());

        if (normalized.isEmpty()) {
            return Set.of();
        }

        Map<String, Tag> existingByName = tagRepository.findByNameInIgnoreCase(normalized).stream()
            .collect(Collectors.toMap(t -> t.getName().toLowerCase(Locale.ROOT), Function.identity()));

        Set<String> missingNames = normalized.stream()
            .filter(name -> !existingByName.containsKey(name))
            .collect(Collectors.toSet());

        Set<Tag> result = new HashSet<>(existingByName.values());
        if (!missingNames.isEmpty()) {
            for (String name : missingNames) {
                tagRepository.insertIgnore(name);
            }
            result.addAll(tagRepository.findByNameInIgnoreCase(missingNames));
        }
        return result;
    }
}
