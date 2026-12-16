package com.lolance.memeservice.service;

import com.lolance.memeservice.model.Tag;

import java.util.Set;

public interface TagService {

    Set<Tag> resolveTags(Set<String> rawTagNames);
}
