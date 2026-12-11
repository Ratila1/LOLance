package io.lolance.exchange.api.admin;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.application.auth.AdminPlayerService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/admin/players")
public class AdminPlayerController {
    private final AdminPlayerService adminPlayerService;

    public AdminPlayerController(AdminPlayerService adminPlayerService) {
        this.adminPlayerService = adminPlayerService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExchangeDtos.CreatePlayerResponse create(@Valid @RequestBody ExchangeDtos.CreatePlayerRequest request) {
        return adminPlayerService.createPlayer(request);
    }

    @PostMapping("/{playerId}/rotate-key")
    public ExchangeDtos.ApiKeyResponse rotate(@PathVariable UUID playerId) {
        return adminPlayerService.rotateKey(playerId);
    }
}
