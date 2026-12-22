package io.lolance.notification.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import io.lolance.notification.observability.LogMasker;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

public class TelegramApiClientImpl implements TelegramApiClient {

    private static final LogMasker MASKER = new LogMasker();

    private final RestClient sendRestClient;
    private final RestClient pollRestClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TelegramApiClientImpl(String baseUrl, String botToken, Duration connectTimeout, Duration readTimeout) {
        this(RestClient.builder(), baseUrl, botToken, connectTimeout, readTimeout, Duration.ofSeconds(35));
    }

    public TelegramApiClientImpl(RestClient.Builder restClientBuilder,
                                 String baseUrl,
                                 String botToken,
                                 Duration connectTimeout,
                                 Duration sendReadTimeout,
                                 Duration pollReadTimeout) {
        String normalizedBaseUrl = baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1)
                : baseUrl;
        String apiBase = normalizedBaseUrl + "/bot" + botToken;

        SimpleClientHttpRequestFactory sendFactory = new SimpleClientHttpRequestFactory();
        sendFactory.setConnectTimeout(connectTimeout);
        sendFactory.setReadTimeout(sendReadTimeout);

        this.sendRestClient = restClientBuilder.clone()
                .baseUrl(apiBase)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .requestFactory(sendFactory)
                .build();

        SimpleClientHttpRequestFactory pollFactory = new SimpleClientHttpRequestFactory();
        pollFactory.setConnectTimeout(Duration.ofSeconds(5));
        pollFactory.setReadTimeout(pollReadTimeout);

        this.pollRestClient = restClientBuilder.clone()
                .baseUrl(apiBase)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .requestFactory(pollFactory)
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

            return sendRestClient.post()
                    .uri("/sendMessage")
                    .body(requestBody)
                    .exchange((request, rawResponse) -> toTelegramResponse(rawResponse));

        } catch (RestClientException e) {
            throw new TelegramApiException("Failed to send message: " + MASKER.mask(e.getMessage()));
        } catch (Exception e) {
            throw new TelegramApiException("Failed to parse response: " + MASKER.mask(e.getMessage()));
        }
    }

    @Override
    public TelegramResponse getUpdates(int offset, int limit, int timeout) {
        try {
            return pollRestClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/getUpdates")
                            .queryParam("offset", offset)
                            .queryParam("limit", limit)
                            .queryParam("timeout", timeout)
                            .build())
                    .exchange((request, rawResponse) -> toTelegramResponse(rawResponse));

        } catch (RestClientException e) {
            throw new TelegramApiException("Failed to get updates: " + MASKER.mask(e.getMessage()));
        } catch (Exception e) {
            throw new TelegramApiException("Failed to parse response: " + MASKER.mask(e.getMessage()));
        }
    }

    private TelegramResponse toTelegramResponse(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse rawResponse) {
        try {
            String body = new String(rawResponse.getBody().readAllBytes(), StandardCharsets.UTF_8);
            return new TelegramResponse(rawResponse.getStatusCode().value(), body, parseJsonSafely(body));
        } catch (IOException e) {
            throw new TelegramApiException("Failed to read response", e);
        }
    }

    private Map<String, Object> parseJsonSafely(String body) {
        if (body == null || body.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(body, new TypeReference<Map<String, Object>>() {});
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    public static class TelegramApiException extends RuntimeException {
        public TelegramApiException(String message) {
            super(message);
        }

        public TelegramApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}