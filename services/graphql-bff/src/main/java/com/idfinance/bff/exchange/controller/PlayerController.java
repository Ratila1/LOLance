package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.player.CreatePlayerInput;
import com.idfinance.bff.exchange.dto.player.CreatePlayerRequest;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.service.PlayerService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import java.util.UUID;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class PlayerController {

    private final PlayerService playerService;

    @QueryMapping
    public PlayerMeDto me(
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return playerService.getMe(safeAuth(auth));
    }


    @MutationMapping
    public ApiKeyResponse createPlayer(
            @ContextValue(name = "adminToken", required = false) String adminToken,
            @Argument CreatePlayerInput input
    ) {
        return playerService.createPlayer(
                adminToken,
                new CreatePlayerRequest(input.displayName(), input.kind().name())
        );
    }

    @MutationMapping
    public ApiKeyResponse rotatePlayerApiKey(
            @ContextValue(name = "adminToken", required = false) String adminToken,
            @Argument UUID playerId
    ) {
        return playerService.rotatePlayerApiKey(adminToken, playerId);
    }
}