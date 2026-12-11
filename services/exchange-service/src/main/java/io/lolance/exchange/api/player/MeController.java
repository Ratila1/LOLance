package io.lolance.exchange.api.player;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.auth.ApiKeyService;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me")
public class MeController {
    private final PlayerRepository playerRepository;
    private final ApiKeyService apiKeyService;

    public MeController(PlayerRepository playerRepository, ApiKeyService apiKeyService) {
        this.playerRepository = playerRepository;
        this.apiKeyService = apiKeyService;
    }

    @GetMapping
    public ExchangeDtos.PlayerMeResponse me(@AuthenticationPrincipal PlayerPrincipal principal) {
        Player player = requirePlayer(principal);
        return new ExchangeDtos.PlayerMeResponse(
                player.id(),
                player.displayName(),
                player.kind().name(),
                principal.email()
        );
    }

    /**
     * Issues a new API key for the authenticated player (for bot/trading API usage) and revokes previous keys.
     * The raw key is returned only once.
     */
    @PostMapping("/api-key/rotate")
    public ExchangeDtos.ApiKeyResponse rotateApiKey(@AuthenticationPrincipal PlayerPrincipal principal) {
        Player player = requirePlayer(principal);
        String apiKey = apiKeyService.rotateKey(player.id(), "self-service");
        return new ExchangeDtos.ApiKeyResponse(player.id(), apiKey);
    }

    private Player requirePlayer(PlayerPrincipal principal) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required");
        }
        return playerRepository.findById(principal.playerId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
    }
}
