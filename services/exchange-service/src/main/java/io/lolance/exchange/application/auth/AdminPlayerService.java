package io.lolance.exchange.application.auth;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.tracing.TraceContextPropagator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class AdminPlayerService {
    private static final String TOPIC_PLAYERS = "players";

    private final PlayerRepository playerRepository;
    private final ExchangeCoreService exchangeCoreService;
    private final ApiKeyService apiKeyService;
private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final TraceContextPropagator traceContextPropagator;
    private final long initialBalanceMinor;

    public AdminPlayerService(PlayerRepository playerRepository,
                              ExchangeCoreService exchangeCoreService,
                              ApiKeyService apiKeyService,
OutboxRepository outboxRepository,
                              ObjectMapper objectMapper,
                              TraceContextPropagator traceContextPropagator,
                              @Value("${exchange.bootstrap.initial-balance-minor:1000000}") long initialBalanceMinor) {
        this.playerRepository = playerRepository;
        this.exchangeCoreService = exchangeCoreService;
        this.apiKeyService = apiKeyService;
this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.traceContextPropagator = traceContextPropagator;
        this.initialBalanceMinor = initialBalanceMinor;
    }

    @Transactional
    public ExchangeDtos.CreatePlayerResponse createPlayer(ExchangeDtos.CreatePlayerRequest request) {
        PlayerKind kind = parseKind(request.kind());
        if (kind == PlayerKind.SYSTEM) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Cannot create SYSTEM player via API");
        }
        Instant now = Instant.now();
        UUID playerId = UUID.randomUUID();
        Player player = new Player(playerId, request.displayName().trim(), kind, PlayerStatus.ACTIVE, null, null, now, now);
        playerRepository.insert(player);

        long balance = kind == PlayerKind.MARKET_MAKER ? 0L : initialBalanceMinor;
        exchangeCoreService.createAccount(playerId, balance);

        String apiKey = apiKeyService.issueKey(playerId, "default");
        publishPlayerRegistered(player, balance, now);
        return new ExchangeDtos.CreatePlayerResponse(playerId, apiKey);
    }

    @Transactional
    public ExchangeDtos.ApiKeyResponse rotateKey(UUID playerId) {
        playerRepository.findById(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
        String apiKey = apiKeyService.rotateKey(playerId, "rotated");
        return new ExchangeDtos.ApiKeyResponse(playerId, apiKey);
    }

    private void publishPlayerRegistered(Player player, long initialBalanceMinor, Instant now) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            UUID eventId = UUID.randomUUID();
            payload.put("eventId", eventId.toString());
            payload.put("occurredAt", now.toString());
            payload.put("schemaVersion", 1);
            payload.put("playerId", player.id().toString());
            payload.put("displayName", player.displayName());
            payload.put("kind", player.kind().name());
            payload.put("initialBalanceMinor", initialBalanceMinor);
            String json = objectMapper.writeValueAsString(payload);
            outboxRepository.insert(OutboxMessage.pending(eventId, TOPIC_PLAYERS,
                    player.id().toString(), "PlayerRegistered", json, traceContextPropagator.currentTraceparent(), now));
        } catch (JacksonException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Failed to serialize PlayerRegistered event");
        }
    }

    private PlayerKind parseKind(String raw) {
        if (raw == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "kind is required");
        }
        try {
            return PlayerKind.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Unknown player kind: " + raw);
        }
    }
}
