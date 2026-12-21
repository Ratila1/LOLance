package com.lolance.memeservice.service.impl;

import java.util.Locale;

/**
 * Perceptual hash (64-bit hex phash) comparison helpers using Hamming distance.
 */
final class PhashUtils {

    private PhashUtils() {
    }

    static String normalize(String phash) {
        if (phash == null) {
            return "";
        }
        String trimmed = phash.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("0x")) {
            trimmed = trimmed.substring(2);
        }
        return trimmed;
    }

    /**
     * Returns the Hamming distance between two 64-bit hex phashes.
     * Falls back to exact equality (0 / Integer.MAX_VALUE) for non-64-bit or malformed inputs.
     */
    static int hammingDistance(String first, String second) {
        String a = normalize(first);
        String b = normalize(second);
        if (a.isEmpty() || b.isEmpty()) {
            return Integer.MAX_VALUE;
        }
        if (a.equals(b)) {
            return 0;
        }
        Long parsedA = parseHex64(a);
        Long parsedB = parseHex64(b);
        if (parsedA == null || parsedB == null) {
            return Integer.MAX_VALUE;
        }
        return Long.bitCount(parsedA ^ parsedB);
    }

    static boolean isDuplicate(String candidate, String existing, int maxDistance) {
        if (maxDistance < 0) {
            return false;
        }
        return hammingDistance(candidate, existing) <= maxDistance;
    }

    private static Long parseHex64(String hex) {
        if (hex.length() > 16) {
            return null;
        }
        try {
            return Long.parseUnsignedLong(hex, 16);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
