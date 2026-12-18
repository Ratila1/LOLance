package com.lolance.memeservice.integration;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.lolance.memeservice.repository.IngestionCheckpointRepository;
import com.lolance.memeservice.repository.MemeRepository;
import com.lolance.memeservice.repository.MemeViralitySnapshotRepository;
import com.lolance.memeservice.repository.NewsItemRepository;
import com.lolance.memeservice.repository.OutboxEventRepository;
import com.lolance.memeservice.repository.TagRepository;
import com.lolance.memeservice.service.impl.ReactionBufferService;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

@Tag("integration")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class BaseIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
        DockerImageName.parse("postgres:17-alpine")
    );

    protected static final WireMockServer WIREMOCK = new WireMockServer(
        WireMockConfiguration.options().dynamicPort()
    );

    @TempDir
    static Path tempStorageDir;

    protected static final String TEST_INTERNAL_TOKEN = "test-internal-token";
    protected static final String TEST_ADMIN_TOKEN = "test-admin-token";

    static {
        POSTGRES.start();
        WIREMOCK.start();
    }

    @DynamicPropertySource
    static void registerDynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("meme.storage.type", () -> "local");
        registry.add("meme.storage.base-path", () -> tempStorageDir.toAbsolutePath().toString());
        registry.add("meme.hype-news.enabled", () -> "false");
        registry.add("meme.hype-news.base-url", WIREMOCK::baseUrl);
        registry.add("meme.starter-db.enabled", () -> "false");
        registry.add("meme.kafka.enabled", () -> "true");
        registry.add("meme.listing.min-likes", () -> "0");
        registry.add("meme.listing.min-virality-score", () -> "0");
        registry.add("lolance.security.internal-token", () -> TEST_INTERNAL_TOKEN);
        registry.add("lolance.security.admin-token", () -> TEST_ADMIN_TOKEN);
        registry.add("lolance.security.api-key.exchange-url", WIREMOCK::baseUrl);
    }

    @LocalServerPort
    protected int port;

    @MockitoBean
    protected KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    protected MemeRepository memeRepository;
    @Autowired
    protected MemeViralitySnapshotRepository snapshotRepository;
    @Autowired
    protected NewsItemRepository newsItemRepository;
    @Autowired
    protected OutboxEventRepository outboxEventRepository;
    @Autowired
    protected IngestionCheckpointRepository checkpointRepository;
    @Autowired
    protected TagRepository tagRepository;
    @Autowired
    protected ReactionBufferService reactionBufferService;

    protected RestClient restClient;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void resetBaseState() {
        restClient = RestClient.builder()
            .baseUrl("http://localhost:" + port)
            .build();

        WIREMOCK.resetAll();

        reset(kafkaTemplate);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
            .thenReturn(new CompletableFuture<>());

        newsItemRepository.deleteAllInBatch();
        outboxEventRepository.deleteAllInBatch();
        checkpointRepository.deleteAllInBatch();
        snapshotRepository.deleteAllInBatch();
        memeRepository.deleteAll();
        tagRepository.deleteAllInBatch();
        reactionBufferService.clear();
    }
}
