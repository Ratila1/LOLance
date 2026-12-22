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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/me")
public class MeController {
    private static final int MAX_AVATAR_URL_LENGTH = 300_000;
    private static final Pattern ALLOWED_AVATAR = Pattern.compile(
            "^(https?://\\S+|data:image/(png|jpeg|jpg|webp|gif);base64,[A-Za-z0-9+/=]+)$",
            Pattern.CASE_INSENSITIVE
    );

    private final PlayerRepository playerRepository;
    private final ApiKeyService apiKeyService;

    public MeController(PlayerRepository playerRepository, ApiKeyService apiKeyService) {
        this.playerRepository = playerRepository;
        this.apiKeyService = apiKeyService;
    }

    @GetMapping
    public ExchangeDtos.PlayerMeResponse me(@AuthenticationPrincipal PlayerPrincipal principal) {
        Player player = requirePlayer(principal);
        return toResponse(player, principal.email());
    }

    /**
     * Updates or clears the authenticated player's avatar (HTTP(S) URL or small base64 data:image URI).
     */
    @PutMapping("/avatar")
    public ExchangeDtos.PlayerMeResponse updateAvatar(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @RequestBody ExchangeDtos.UpdateAvatarRequest request
    ) {
        Player player = requirePlayer(principal);
        String normalized = normalizeAvatarUrl(request == null ? null : request.avatarUrl());
        playerRepository.updateAvatarUrl(player.id(), normalized);
        Player updated = playerRepository.findById(player.id()).orElse(player);
        return toResponse(updated, principal.email());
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

    private static ExchangeDtos.PlayerMeResponse toResponse(Player player, String email) {
        return new ExchangeDtos.PlayerMeResponse(
                player.id(),
                player.displayName(),
                player.kind().name(),
                email,
                player.avatarUrl()
        );
    }

    private static String normalizeAvatarUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_AVATAR_URL_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Avatar image is too large");
        }
        if (!ALLOWED_AVATAR.matcher(trimmed).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION",
                    "Avatar must be an http(s) URL or a base64 PNG/JPEG/WEBP/GIF data URI");
        }
        return trimmed;
    }

    private Player requirePlayer(PlayerPrincipal principal) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required");
        }
        return playerRepository.findById(principal.playerId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
    }
}
