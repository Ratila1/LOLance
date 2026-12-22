package com.idfinance.bff.core.util;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpExchangeAdapter;
import org.springframework.web.service.invoker.HttpRequestValues;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class HttpClientBuilder {

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration DEFAULT_RESPONSE_TIMEOUT = Duration.ofSeconds(5);

    private final ApiExceptionResolver apiExceptionResolver;
    private final Map<ClientKey, RestClient> restClients = new ConcurrentHashMap<>();

    private record ClientKey(String baseUrl, Duration connectTimeout, Duration responseTimeout) {
    }

    public <T> T createHttpClient(String baseUrl, Class<T> clientType) {
        return createHttpClient(baseUrl, clientType, DEFAULT_CONNECT_TIMEOUT, DEFAULT_RESPONSE_TIMEOUT);
    }

    public <T> T createHttpClient(
            String baseUrl,
            Class<T> clientType,
            Duration connectTimeout,
            Duration responseTimeout
    ) {
        ClientKey key = new ClientKey(baseUrl, connectTimeout, responseTimeout);
        RestClient restClient = restClients.computeIfAbsent(key, this::buildRestClient);
        RestClientAdapter adapter = RestClientAdapter.create(restClient);
        HttpServiceProxyFactory factory = HttpServiceProxyFactory
                .builderFor(transientErrorTranslationFilter(adapter))
                .build();
        return factory.createClient(clientType);
    }

    private RestClient buildRestClient(ClientKey key) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(key.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(key.responseTimeout());

        return RestClient.builder()
                .baseUrl(key.baseUrl())
                .requestFactory(requestFactory)
                .defaultStatusHandler(
                        status -> status.is4xxClientError() || status.is5xxServerError(),
                        apiExceptionResolver::toExchangeApiException
                )
                .build();
    }

    static HttpExchangeAdapter transientErrorTranslationFilter(HttpExchangeAdapter delegate) {
        return new HttpExchangeAdapter() {
            @Override
            public boolean supportsRequestAttributes() {
                return delegate.supportsRequestAttributes();
            }

            @Override
            public void exchange(HttpRequestValues requestValues) {
                translate(() -> {
                    delegate.exchange(requestValues);
                    return null;
                });
            }

            @Override
            public HttpHeaders exchangeForHeaders(HttpRequestValues requestValues) {
                return translate(() -> delegate.exchangeForHeaders(requestValues));
            }

            @Override
            public <T> T exchangeForBody(
                    HttpRequestValues requestValues,
                    ParameterizedTypeReference<T> bodyType
            ) {
                return translate(() -> delegate.exchangeForBody(requestValues, bodyType));
            }

            @Override
            public ResponseEntity<Void> exchangeForBodilessEntity(HttpRequestValues requestValues) {
                return translate(() -> delegate.exchangeForBodilessEntity(requestValues));
            }

            @Override
            public <T> ResponseEntity<T> exchangeForEntity(
                    HttpRequestValues requestValues,
                    ParameterizedTypeReference<T> bodyType
            ) {
                return translate(() -> delegate.exchangeForEntity(requestValues, bodyType));
            }
        };
    }

    private static <T> T translate(Supplier<T> call) {
        try {
            return call.get();
        } catch (Throwable throwable) {
            Throwable translated = translateTransientFailure(throwable);
            if (translated instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (translated instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(translated);
        }
    }

    static Throwable translateTransientFailure(Throwable throwable) {
        if (throwable instanceof ExchangeApiException apiException) {
            if (apiException.getStatus() >= 500) {
                return TransientUpstreamException.unavailable(apiException.getTraceId(), apiException);
            }
            return throwable;
        }
        if (throwable instanceof TransientUpstreamException) {
            return throwable;
        }
        if (hasTimeoutCause(throwable)) {
            return TransientUpstreamException.timeout(throwable);
        }
        if (hasCause(throwable, ResourceAccessException.class)) {
            return TransientUpstreamException.unavailable(throwable);
        }
        return throwable;
    }

    static boolean hasTimeoutCause(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof TimeoutException
                    || current instanceof SocketTimeoutException
                    || current instanceof HttpTimeoutException) {
                return true;
            }
            current = nextCause(current);
        }
        return false;
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        Throwable current = throwable;
        while (current != null) {
            if (type.isInstance(current)) {
                return true;
            }
            current = nextCause(current);
        }
        return false;
    }

    private static Throwable nextCause(Throwable throwable) {
        Throwable cause = throwable.getCause();
        return cause == throwable ? null : cause;
    }
}
