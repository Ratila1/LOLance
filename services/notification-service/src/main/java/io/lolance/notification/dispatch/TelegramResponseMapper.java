package io.lolance.notification.dispatch;

import io.lolance.notification.domain.SendNotification;

import java.util.Map;

public class TelegramResponseMapper {

    public static NotificationSender.SendOutcome parse(int statusCode, String body) {
        return switch (statusCode) {
            case 200 -> parseSuccess(body);
            case 429 -> parseRateLimit(body);
            case 400 -> parseBadRequest(body);
            case 403 -> parseForbidden(body);
            default -> new NotificationSender.SendOutcome.TemporaryFailure(
                    new RuntimeException("HTTP " + statusCode + ": " + body));
        };
    }

    private static NotificationSender.SendOutcome parseSuccess(String body) {
        try {
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            var parsed = mapper.readValue(body, Map.class);
            var result = (Map<String, Object>) parsed.get("result");
            if (result != null && result.containsKey("message_id")) {
                long messageId = ((Number) result.get("message_id")).longValue();
                return new NotificationSender.SendOutcome.Delivered(messageId);
            }
        } catch (Exception e) {
            // Fall through to temporary failure
        }
        return new NotificationSender.SendOutcome.TemporaryFailure(
                new RuntimeException("Unexpected success response: " + body));
    }

    private static NotificationSender.SendOutcome parseRateLimit(String body) {
        try {
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            var parsed = mapper.readValue(body, Map.class);
            var parameters = (Map<String, Object>) parsed.get("parameters");
            if (parameters != null && parameters.containsKey("retry_after")) {
                int retryAfter = ((Number) parameters.get("retry_after")).intValue();
                if (retryAfter > 0) {
                    return new NotificationSender.SendOutcome.RateLimited(retryAfter);
                }
            }
        } catch (Exception e) {
            // Fall through to default 5 seconds
        }
        // Default fallback: 5 seconds
        return new NotificationSender.SendOutcome.RateLimited(5);
    }

    private static NotificationSender.SendOutcome parseBadRequest(String body) {
        String lowerBody = body.toLowerCase();
        if (lowerBody.contains("chat not found")) {
            return new NotificationSender.SendOutcome.PermanentlyFailed(
                    NotificationSender.SendOutcome.ChatGoneReason.CHAT_NOT_FOUND);
        }
        if (lowerBody.contains("user is deactivated")) {
            return new NotificationSender.SendOutcome.PermanentlyFailed(
                    NotificationSender.SendOutcome.ChatGoneReason.USER_DEACTIVATED);
        }
        if (lowerBody.contains("can't parse entities") || lowerBody.contains("can't parse html")) {
            return new NotificationSender.SendOutcome.TemporaryFailure(
                    new RuntimeException("HTML parse error: " + body));
        }
        // Other 400 errors - treat as temporary
        return new NotificationSender.SendOutcome.TemporaryFailure(
                new RuntimeException("Bad request: " + body));
    }

    private static NotificationSender.SendOutcome parseForbidden(String body) {
        String lowerBody = body.toLowerCase();
        if (lowerBody.contains("bot was blocked by the user") || lowerBody.contains("bot was kicked")) {
            return new NotificationSender.SendOutcome.PermanentlyFailed(
                    NotificationSender.SendOutcome.ChatGoneReason.FORBIDDEN);
        }
        return new NotificationSender.SendOutcome.PermanentlyFailed(
                NotificationSender.SendOutcome.ChatGoneReason.FORBIDDEN);
    }
}