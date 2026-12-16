package io.lolance.notification.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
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

    private final RestClient restClient;
    private final String botToken;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TelegramApiClientImpl(String baseUrl, String botToken, Duration connectTimeout, Duration readTimeout) {
        this.botToken = botToken;
        String normalizedBaseUrl = baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1)
                : baseUrl;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);

        this.restClient = RestClient.builder()
                .baseUrl(normalizedBaseUrl + "/bot" + botToken)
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
                    .exchange((request, rawResponse) -> toTelegramResponse(rawResponse));

            return response;

        } catch (RestClientException e) {
            throw new TelegramApiException("Failed to send message", e);
        } catch (Exception e) {
            throw new TelegramApiException("Failed to parse response", e);
        }
    }

    @Override
    public TelegramResponse getUpdates(int offset, int limit, int timeout) {
        try {
            return restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/getUpdates")
                            .queryParam("offset", offset)
                            .queryParam("limit", limit)
                            .queryParam("timeout", timeout)
                            .build())
                    .exchange((request, rawResponse) -> toTelegramResponse(rawResponse));

        } catch (RestClientException e) {
            throw new TelegramApiException("Failed to get updates", e);
        } catch (Exception e) {
            throw new TelegramApiException("Failed to parse response", e);
        }
    }

    private TelegramResponse toTelegramResponse(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse rawResponse) {
        try {
            String body = new String(rawResponse.getBody().readAllBytes(), StandardCharsets.UTF_8);
            var parsed = objectMapper.readValue(body, new TypeReference<Map<String, Object>>() {});
            return new TelegramResponse(rawResponse.getStatusCode().value(), body, parsed);
        } catch (IOException e) {
            throw new TelegramApiException("Failed to parse response", e);
        }
    }

    public static class TelegramApiException extends RuntimeException {
        public TelegramApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}