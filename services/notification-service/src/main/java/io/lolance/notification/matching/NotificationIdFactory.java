package io.lolance.notification.matching;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

public final class NotificationIdFactory {

    private static final MessageDigest SHA256;

    static {
        try {
            SHA256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private NotificationIdFactory() {}

    public static String of(UUID subscriptionId, String sourceId) {
        String input = subscriptionId + ":" + sourceId;
        byte[] hash = SHA256.digest(input.getBytes(StandardCharsets.UTF_8));
        return bytesToHex(hash);
    }

    public static String ofDigest(UUID subscriptionId, String digestDay, String runId) {
        String input = subscriptionId + ":" + digestDay + ":manual:" + runId;
        byte[] hash = SHA256.digest(input.getBytes(StandardCharsets.UTF_8));
        return bytesToHex(hash);
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}