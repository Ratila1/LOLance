package io.lolance.exchange.application.auth;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class AdminPlayerService {
    private final PlayerRepository playerRepository;
    private final ExchangeCoreService exchangeCoreService;
    private final ApiKeyService apiKeyService;
    private final long initialBalanceMinor;

    public AdminPlayerService(PlayerRepository playerRepository,
                              ExchangeCoreService exchangeCoreService,
                              ApiKeyService apiKeyService,
                              @Value("${exchange.bootstrap.initial-balance-minor:1000000}") long initialBalanceMinor) {
        this.playerRepository = playerRepository;
        this.exchangeCoreService = exchangeCoreService;
        this.apiKeyService = apiKeyService;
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
        return new ExchangeDtos.CreatePlayerResponse(playerId, apiKey);
    }

    @Transactional
    public ExchangeDtos.ApiKeyResponse rotateKey(UUID playerId) {
        playerRepository.findById(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
        String apiKey = apiKeyService.rotateKey(playerId, "rotated");
        return new ExchangeDtos.ApiKeyResponse(playerId, apiKey);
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
