package io.lolance.notification.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.Map;

public class TelegramApiClientImpl implements TelegramApiClient {

    private final RestClient restClient;
    private final String botToken;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TelegramApiClientImpl(String botToken, Duration connectTimeout, Duration readTimeout) {
        this.botToken = botToken;
        
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        
        this.restClient = RestClient.builder()
                .baseUrl("https://api.telegram.org/bot" + botToken)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .requestFactory(factory)
                .build();
    }

    @Override
    public TelegramResponse sendMessage(long chatId, String text, String parseMode) {
        try {
            var requestBody = Map.of(
                    "chat_id", chatId,
                    "text", text,
                    "parse_mode", parseMode
            );

            var response = restClient.post()
                    .uri("/sendMessage")
                    .body(requestBody)
                    .retrieve()
                    .toEntity(String.class);

            var parsed = objectMapper.readValue(response.getBody(), new TypeReference<Map<String, Object>>() {});
            return new TelegramResponse(response.getStatusCode().value(), response.getBody(), parsed);

        } catch (RestClientException e) {
            throw new TelegramApiException("Failed to send message", e);
        } catch (Exception e) {
            throw new TelegramApiException("Failed to parse response", e);
        }
    }

    @Override
    public TelegramResponse getUpdates(int offset, int limit, int timeout) {
        try {
            var response = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/getUpdates")
                            .queryParam("offset", offset)
                            .queryParam("limit", limit)
                            .queryParam("timeout", timeout)
                            .build())
                    .retrieve()
                    .toEntity(String.class);

            var parsed = objectMapper.readValue(response.getBody(), new TypeReference<Map<String, Object>>() {});
            return new TelegramResponse(response.getStatusCode().value(), response.getBody(), parsed);

        } catch (RestClientException e) {
            throw new TelegramApiException("Failed to get updates", e);
        } catch (Exception e) {
            throw new TelegramApiException("Failed to parse response", e);
        }
    }

    public static class TelegramApiException extends RuntimeException {
        public TelegramApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}