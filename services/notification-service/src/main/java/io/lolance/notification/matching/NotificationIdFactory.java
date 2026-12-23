package io.lolance.notification.matching;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

public final class NotificationIdFactory {

    private static final HexFormat HEX = HexFormat.of();

    private NotificationIdFactory() {}

    public static String of(UUID subscriptionId, String sourceId) {
        return sha256Hex(subscriptionId + ":" + sourceId);
    }

    public static String ofDigest(UUID subscriptionId, String digestDay, String runId) {
        String input = (runId == null || runId.isBlank())
                ? subscriptionId + ":" + digestDay
                : subscriptionId + ":" + digestDay + ":manual:" + runId;
        return sha256Hex(input);
    }

    public static String ofMarketPrice(UUID subscriptionId, Instant triggeredAt, long priceMinor) {
        return sha256Hex(subscriptionId + ":market:" + triggeredAt.toEpochMilli() + ":" + priceMinor);
    }

    private static String sha256Hex(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}