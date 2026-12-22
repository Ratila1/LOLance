package io.lolance.marketmaker.http;

import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * One exchange of a request/response pair over the shared {@link HttpClient}.
 *
 * <p>Calls are bounded twice: {@link Deadline#timeoutFor} decides how long this call may take, and
 * the entire response including its body is collected by a bounded {@link java.net.http.HttpResponse.BodySubscriber}
 * inside {@code sendAsync(...).get(timeout)}. The outer future does not complete until the body
 * is fully read (or the size limit is exceeded), and {@code cancel(true)} aborts it on timeout.
 * Bodies are read through {@link #MAX_BODY_BYTES} and never buffered beyond the limit.</p>
 */
public final class HttpTransport {

    public static final int MAX_BODY_BYTES = 4 * 1024 * 1024;

    private final HttpClient http;
    private final ObjectMapper json;

    public HttpTransport(HttpClient http, ObjectMapper json) {
        this.http = http;
        this.json = json;
    }

    public ObjectMapper json() {
        return json;
    }

    public RawResponse send(HttpRequest.Builder builder, Duration cap, Deadline deadline) {
        Duration timeout = deadline.timeoutFor("http call", cap);
        HttpRequest request = builder.timeout(timeout).build();
        CompletableFuture<HttpResponse<byte[]>> call =
                http.sendAsync(request, info -> new LimitedBodySubscriber());
        HttpResponse<byte[]> response;
        try {
            response = call.get(Math.max(1L, timeout.toNanos()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            call.cancel(true);
            throw new TransportException("TIMEOUT", "no response within " + timeout.toMillis() + " ms", true, e);
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            throw new TransportException("INTERRUPTED", "interrupted while waiting for the response", false, e);
        } catch (ExecutionException e) {
            Throwable cause = unwrap(e.getCause() == null ? e : e.getCause());
            if (cause instanceof TransportException transportException) {
                throw transportException;
            }
            if (cause instanceof HttpTimeoutException) {
                throw new TransportException("TIMEOUT", "request timed out", true, cause);
            }
            if (cause instanceof IOException) {
                throw new TransportException("NETWORK_ERROR", "request failed", true, cause);
            }
            throw new TransportException("UNEXPECTED", "request failed", false, cause);
        }
        return new RawResponse(response.statusCode(),
                new String(response.body(), StandardCharsets.UTF_8), response.headers());
    }

    private static Throwable unwrap(Throwable cause) {
        Throwable current = cause;
        for (int depth = 0; depth < 8 && current != null; depth++) {
            if (current instanceof CompletionException || current instanceof ExecutionException) {
                if (current.getCause() == null) {
                    return current;
                }
                current = current.getCause();
            } else {
                return current;
            }
        }
        return current == null ? new IllegalStateException("missing request failure cause") : current;
    }

    /**
     * Collects the whole body into memory up to {@link #MAX_BODY_BYTES}; exceeding the limit
     * completes the body exceptionally and cancels the subscription immediately.
     */
    private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {

        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;
        private long received;
        private boolean done;

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            if (done) {
                subscription.cancel();
                return;
            }
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (done) {
                return;
            }
            for (ByteBuffer item : items) {
                if (item == null) {
                    continue;
                }
                int length = item.remaining();
                if (received + length > MAX_BODY_BYTES) {
                    done = true;
                    result.completeExceptionally(new TransportException("RESPONSE_TOO_LARGE",
                            "response body is larger than " + MAX_BODY_BYTES + " bytes", false, null));
                    if (subscription != null) {
                        subscription.cancel();
                    }
                    return;
                }
                byte[] chunk = new byte[length];
                item.get(chunk);
                buffer.write(chunk, 0, length);
                received += length;
            }
            if (!done && subscription != null) {
                subscription.request(1);
            }
        }

        @Override
        public void onError(Throwable throwable) {
            if (done) {
                return;
            }
            done = true;
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            if (done) {
                return;
            }
            done = true;
            result.complete(buffer.toByteArray());
        }
    }
}
