package io.lolance.marketmaker.http;

import com.sun.net.httpserver.HttpServer;
import io.lolance.marketmaker.time.TimeSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpTransportTest {

    private final CountDownLatch releaseSlowBody = new CountDownLatch(1);
    private HttpServer server;
    private ExecutorService executor;
    private HttpTransport transport;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        executor = Executors.newVirtualThreadPerTaskExecutor();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/ok", exchange -> {
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/slow-body", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("{\"partial\":true".getBytes(StandardCharsets.UTF_8));
                out.flush();
                releaseSlowBody.await(5, TimeUnit.SECONDS);
                out.write("}".getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.createContext("/too-large", exchange -> {
            byte[] chunk = new byte[65_536];
            Arrays.fill(chunk, (byte) 'a');
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int i = 0; i <= HttpTransport.MAX_BODY_BYTES / chunk.length; i++) {
                    out.write(chunk);
                }
            } catch (IOException ignored) {
                // The client cancels the subscription once the limit is crossed.
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        transport = new HttpTransport(
                HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .executor(executor)
                        .build(),
                HttpClientConfig.newJsonMapper());
    }

    @AfterEach
    void tearDown() {
        releaseSlowBody.countDown();
        if (server != null) {
            server.stop(0);
        }
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Test
    void readsNormalResponseWithinDeadline() {
        RawResponse response = transport.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/ok")).GET(),
                Duration.ofSeconds(2),
                Deadline.after(Duration.ofSeconds(2), TimeSource.SYSTEM));

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"ok\":true}");
    }

    @Test
    void slowBodyIsBoundedByTheCallDeadline() {
        long started = System.nanoTime();

        assertThatThrownBy(() -> transport.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/slow-body")).GET(),
                Duration.ofSeconds(2),
                Deadline.after(Duration.ofMillis(300), TimeSource.SYSTEM)))
                .isInstanceOfSatisfying(TransportException.class, e -> {
                    assertThat(e.code()).isEqualTo("TIMEOUT");
                    assertThat(e.retryable()).isTrue();
                });

        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        assertThat(elapsed).isLessThan(Duration.ofMillis(1200));
    }

    @Test
    void oversizedBodyIsRejectedWithoutBufferingPastTheLimit() {
        assertThatThrownBy(() -> transport.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/too-large")).GET(),
                Duration.ofSeconds(3),
                Deadline.after(Duration.ofSeconds(3), TimeSource.SYSTEM)))
                .isInstanceOfSatisfying(TransportException.class, e -> {
                    assertThat(e.code()).isEqualTo("RESPONSE_TOO_LARGE");
                    assertThat(e.retryable()).isFalse();
                });
    }
}
