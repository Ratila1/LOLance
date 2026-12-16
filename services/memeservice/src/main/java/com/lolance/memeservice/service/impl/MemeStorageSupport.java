package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.exception.MemeStorageException;

import java.util.Base64;

final class MemeStorageSupport {

    private MemeStorageSupport() {
    }

    static byte[] decodeBase64(String base64Content) {
        try {
            return Base64.getDecoder().decode(base64Content);
        } catch (IllegalArgumentException ex) {
            throw new MemeStorageException("Invalid base64 image payload", ex);
        }
    }

    static String resolveExtension(String contentType) {
        if (contentType == null) {
            return ".webp";
        }
        return switch (contentType.toLowerCase()) {
            case "image/png" -> ".png";
            case "image/jpeg", "image/jpg" -> ".jpg";
            case "image/gif" -> ".gif";
            default -> ".webp";
        };
    }
}
