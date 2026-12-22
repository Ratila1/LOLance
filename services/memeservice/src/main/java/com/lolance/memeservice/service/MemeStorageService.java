package com.lolance.memeservice.service;

import org.springframework.core.io.Resource;

public interface MemeStorageService {

    StoredImage saveBase64(String base64Content, String contentType);

    StoredImage saveBytes(byte[] bytes, String contentType);

    Resource loadAsResource(String relativePath);

    default void deleteQuietly(String relativePath) {
    }

    record StoredImage(String relativePath, long sizeBytes) {
    }
}
