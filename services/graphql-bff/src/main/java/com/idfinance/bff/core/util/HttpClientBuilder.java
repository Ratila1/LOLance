package com.idfinance.bff.core.util;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import io.netty.channel.ChannelOption;
import lombok.RequiredArgsConstructor;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.support.WebClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import reactor.netty.http.client.HttpClient;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.TimeoutException;

@Component
@RequiredArgsConstructor
public class HttpClientBuilder {

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration DEFAULT_RESPONSE_TIMEOUT = Duration.ofSeconds(5);

    private final ApiExceptionResolver apiExceptionResolver;

    public <T> T createHttpClient(String baseUrl, Class<T> clientType) {
        return createHttpClient(baseUrl, clientType, DEFAULT_CONNECT_TIMEOUT, DEFAULT_RESPONSE_TIMEOUT);
    }

    public <T> T createHttpClient(
            String baseUrl,
            Class<T> clientType,
            Duration connectTimeout,
            Duration responseTimeout
    ) {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, Math.toIntExact(connectTimeout.toMillis()))
                .responseTimeout(responseTimeout);
        WebClient webClient = WebClient.builder()
                .baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .filter(transientErrorTranslationFilter())
                .defaultStatusHandler(
                        status -> status.is4xxClientError() || status.is5xxServerError(),
                        apiExceptionResolver::toExchangeApiException
                )
                .build();
        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        HttpServiceProxyFactory factory = HttpServiceProxyFactory.builderFor(adapter).build();
        return factory.createClient(clientType);
    }

    static ExchangeFilterFunction transientErrorTranslationFilter() {
        return (request, next) -> next.exchange(request)
                .onErrorMap(HttpClientBuilder::translateTransientFailure);
    }

    static Throwable translateTransientFailure(Throwable throwable) {
        if (throwable instanceof ExchangeApiException || throwable instanceof TransientUpstreamException) {
            return throwable;
        }
        if (hasTimeoutCause(throwable)) {
            return TransientUpstreamException.timeout(throwable);
        }
        if (hasCause(throwable, WebClientRequestException.class)) {
            return TransientUpstreamException.unavailable(throwable);
        }
        return throwable;
    }

    static boolean hasTimeoutCause(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof TimeoutException
                    || current instanceof SocketTimeoutException
                    || current instanceof io.netty.handler.timeout.TimeoutException
                    || current instanceof io.netty.channel.ConnectTimeoutException) {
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
