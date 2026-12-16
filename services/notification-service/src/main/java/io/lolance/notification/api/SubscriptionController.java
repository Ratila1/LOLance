package io.lolance.notification.api;

import io.lolance.notification.api.dto.CreateSubscriptionRequest;
import io.lolance.notification.api.dto.SubscriptionResponse;
import io.lolance.notification.api.dto.TelegramLinkResponse;
import io.lolance.notification.api.dto.TelegramStatusResponse;
import io.lolance.notification.matching.SubscriptionService;
import io.lolance.security.PlayerPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/subscriptions")
public class SubscriptionController {

    private final SubscriptionService subscriptionService;

    public SubscriptionController(SubscriptionService subscriptionService) {
        this.subscriptionService = subscriptionService;
    }

    @PostMapping
    public ResponseEntity<SubscriptionResponse> create(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Valid @RequestBody CreateSubscriptionRequest request) {
        var response = subscriptionService.create(principal.playerId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public List<SubscriptionResponse> getAll(
            @AuthenticationPrincipal PlayerPrincipal principal) {
        return subscriptionService.getAll(principal.playerId());
    }

    @DeleteMapping("/{subscriptionId}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @PathVariable UUID subscriptionId) {
        subscriptionService.delete(principal.playerId(), subscriptionId);
        return ResponseEntity.noContent().build();
    }
}

@RestController
@RequestMapping("/api/telegram")
class TelegramController {

    private final SubscriptionService subscriptionService;

    TelegramController(SubscriptionService subscriptionService) {
        this.subscriptionService = subscriptionService;
    }

    @GetMapping("/link")
    public TelegramLinkResponse getLink(
            @AuthenticationPrincipal PlayerPrincipal principal) {
        return subscriptionService.getTelegramLink(principal.playerId());
    }

    @PostMapping("/link")
    public ResponseEntity<TelegramLinkResponse> generateLink(
            @AuthenticationPrincipal PlayerPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(subscriptionService.generateLinkCode(principal.playerId()));
    }

    @GetMapping("/status")
    public TelegramStatusResponse status(
            @AuthenticationPrincipal PlayerPrincipal principal) {
        return subscriptionService.getTelegramStatus(principal.playerId());
    }

    @DeleteMapping("/link")
    public ResponseEntity<Void> unlink(
            @AuthenticationPrincipal PlayerPrincipal principal) {
        subscriptionService.unlinkTelegram(principal.playerId());
        return ResponseEntity.noContent().build();
    }
}
