package io.lolance.notification.dispatch;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;

public interface TelegramApiClient {
    TelegramResponse sendMessage(long chatId, String text, String parseMode);
    TelegramResponse getUpdates(int offset, int limit, int timeout);
    
    record TelegramResponse(int statusCode, String body, Map<String, Object> parsed) {}
}