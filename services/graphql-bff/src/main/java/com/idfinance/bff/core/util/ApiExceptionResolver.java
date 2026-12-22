package com.idfinance.bff.core.util;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
public class ApiExceptionResolver {
    private final ObjectMapper objectMapper;

    public void toExchangeApiException(HttpRequest request, ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        HttpHeaders headers = response.getHeaders();
        String body = new String(response.getBody().readAllBytes(), charset(headers));
        if (status >= 500) {
            String traceId = extractTraceId(body);
            if (status == 504) {
                throw TransientUpstreamException.timeout(traceId, null);
            }
            throw TransientUpstreamException.unavailable(traceId, null);
        }
        throw parseProblem(status, body, headers);
    }

    private static Charset charset(HttpHeaders headers) {
        MediaType contentType = headers.getContentType();
        return contentType != null && contentType.getCharset() != null
                ? contentType.getCharset()
                : StandardCharsets.UTF_8;
    }

    private ExchangeApiException parseProblem(int status, String body, HttpHeaders headers) {
        if (body == null || body.isBlank()) {
            return new ExchangeApiException(status, null, "HTTP " + status, null, null, headers);
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            String type = textOrNull(node, "type");
            String title = textOrNull(node, "title");
            String detail = textOrNull(node, "detail");
            String instance = textOrNull(node, "instance");
            String code = textOrNull(node, "code");
            String traceId = textOrNull(node, "traceId");
            return new ExchangeApiException(
                    status,
                    code,
                    title != null ? title : "HTTP " + status,
                    detail,
                    traceId,
                    headers,
                    type,
                    instance
            );
        } catch (Exception ignored) {
            return new ExchangeApiException(status, null, "HTTP " + status, body, null, headers);
        }
    }

    private String extractTraceId(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            return textOrNull(node, "traceId");
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return (value != null && !value.isNull()) ? value.asString() : null;
    }
}
