package io.lolance.notification.observability;

import java.util.regex.Pattern;

public class LogMasker {

    // Patterns for masking sensitive data in logs
    public static final Pattern TELEGRAM_BOT_TOKEN = Pattern.compile("/bot([A-Za-z0-9_:\\-%]+)(?=/|\\?|$|\\s|\"|'|\\)|\\])");
    public static final Pattern API_KEY = Pattern.compile("(?i)(api[_-]?key|token)[\"']?\\s*[:=]\\s*[\"']?([^\"'\\s,}+]+)");
    public static final Pattern CHAT_ID = Pattern.compile("(?i)chat[_-]?id[\"']?\\s*[:=]\\s*[\"']?(-?\\d+)");
    public static final Pattern AUTHORIZATION = Pattern.compile("(?i)authorization[\"']?\\s*[:=]\\s*[\"']?(Bearer\\s+[^\"'\\s,}+]+)");
    public static final Pattern X_API_KEY = Pattern.compile("(?i)x-api-key[\"']?\\s*[:=]\\s*[\"']?([^\"'\\s,}+]+)");
    public static final Pattern X_ADMIN_TOKEN = Pattern.compile("(?i)x-admin-token[\"']?\\s*[:=]\\s*[\"']?([^\"'\\s,}+]+)");
    public static final Pattern X_INTERNAL_TOKEN = Pattern.compile("(?i)x-internal-token[\"']?\\s*[:=]\\s*[\"']?([^\"'\\s,}+]+)");

    public String mask(String input) {
        if (input == null) return null;
        
        String result = input;
        result = TELEGRAM_BOT_TOKEN.matcher(result).replaceAll("/bot***");
        result = API_KEY.matcher(result).replaceAll("$1=***");
        result = CHAT_ID.matcher(result).replaceAll(mr -> {
            String chatId = mr.group(1);
            String digits = chatId.startsWith("-") ? chatId.substring(1) : chatId;
            return "chat_id=" + (chatId.startsWith("-") ? "-" : "") + "****" + digits.substring(Math.max(0, digits.length() - 4));
        });
        result = AUTHORIZATION.matcher(result).replaceAll("authorization=***");
        result = X_API_KEY.matcher(result).replaceAll("x-api-key=***");
        result = X_ADMIN_TOKEN.matcher(result).replaceAll("x-admin-token=***");
        result = X_INTERNAL_TOKEN.matcher(result).replaceAll("x-internal-token=***");
        return result;
    }

    public static String maskChatId(long chatId) {
        String value = String.valueOf(chatId);
        return "***" + value.substring(Math.max(0, value.length() - 4));
    }

    public static String sanitizeLogValue(String value) {
        if (value == null) {
            return null;
        }
        String sanitized = value.replaceAll("[\\r\\n\\p{Cntrl}]", "_");
        return sanitized.length() > 128 ? sanitized.substring(0, 128) : sanitized;
    }
}