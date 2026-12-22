package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.exception.MemeStorageException;

import java.util.Base64;
import java.util.Locale;
import java.util.Map;

final class MemeStorageSupport {

    static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    static final int MAX_BASE64_LENGTH = ((MAX_IMAGE_BYTES + 2) / 3) * 4;

    private static final Map<String, String> ALLOWED_CONTENT_TYPES = Map.of(
        "image/png", ".png",
        "image/jpeg", ".jpg",
        "image/jpg", ".jpg",
        "image/gif", ".gif",
        "image/webp", ".webp"
    );

    private MemeStorageSupport() {
    }

    static byte[] decodeBase64(String base64Content) {
        if (base64Content == null || base64Content.isBlank()) {
            throw new MemeStorageException("Image payload must not be empty");
        }
        if (base64Content.length() > MAX_BASE64_LENGTH) {
            throw new MemeStorageException("Image payload exceeds maximum allowed size of " + MAX_IMAGE_BYTES + " bytes");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(base64Content);
            if (decoded.length > MAX_IMAGE_BYTES) {
                throw new MemeStorageException("Image payload exceeds maximum allowed size of " + MAX_IMAGE_BYTES + " bytes");
            }
            return decoded;
        } catch (IllegalArgumentException ex) {
            throw new MemeStorageException("Invalid base64 image payload", ex);
        }
    }

    static String normalizeContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw new MemeStorageException("Image content type must not be empty");
        }
        String normalized = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_CONTENT_TYPES.containsKey(normalized)) {
            throw new MemeStorageException("Unsupported image content type: " + contentType);
        }
        return "image/jpg".equals(normalized) ? "image/jpeg" : normalized;
    }

    static String resolveExtension(String contentType) {
        String normalized = normalizeContentType(contentType);
        return ALLOWED_CONTENT_TYPES.get(normalized);
    }
}
