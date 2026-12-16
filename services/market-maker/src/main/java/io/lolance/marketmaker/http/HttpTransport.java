package io.lolance.marketmaker.http;

import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * One exchange of a request/response pair over the shared {@link HttpClient}.
 *
 * <p>Calls are bounded twice: {@link Deadline#timeoutFor} decides how long this call may take, and
 * the body is read with {@code sendAsync(...).get(timeout)} plus {@code cancel(true)} so the body is
 * bounded too (on JDK 25 {@code HttpRequest.timeout} stops at the response headers). Bodies are
 * read through {@link #MAX_BODY_BYTES} and always closed.</p>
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
        CompletableFuture<HttpResponse<InputStream>> call =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<InputStream> response;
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
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof HttpTimeoutException) {
                throw new TransportException("TIMEOUT", "request timed out", true, cause);
            }
            if (cause instanceof IOException) {
                throw new TransportException("NETWORK_ERROR", "request failed", true, cause);
            }
            throw new TransportException("UNEXPECTED", "request failed", false, cause);
        }
        return new RawResponse(response.statusCode(), readBody(response.body()), response.headers());
    }

    private static String readBody(InputStream stream) {
        try (InputStream in = stream) {
            byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new TransportException("RESPONSE_TOO_LARGE",
                        "response body is larger than " + MAX_BODY_BYTES + " bytes", false, null);
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new TransportException("BODY_READ_ERROR", "could not read the response body", true, e);
        }
    }
}
