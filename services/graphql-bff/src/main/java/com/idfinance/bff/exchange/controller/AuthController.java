package com.idfinance.bff.exchange.controller;

import com.idfinance.bff.exchange.dto.auth.*;
import com.idfinance.bff.exchange.service.AuthService;
import com.idfinance.bff.exchange.service.ExchangeService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.stereotype.Controller;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final ExchangeService exchangeService;

    @MutationMapping
    public AuthResponse login(@Argument LoginInput input) {
        return authService.login(input.email(), input.password());
    }

    @MutationMapping
    public AuthResponse confirmEmailByLink(@Argument String token) {
        return authService.confirmEmailByLink(token);
    }

    @MutationMapping
    public RegisterResponse register(@Argument RegisterInput input) {
        return authService.register(input.email(), input.password(), input.displayName());
    }

    @MutationMapping
    public AuthResponse confirmEmail(@Argument String token) {
        return authService.confirmEmail(token);
    }

    @MutationMapping
    public boolean resendVerification(@Argument String email) {
        return authService.resendVerification(email);
    }

    @MutationMapping
    public ApiKeyPayloadOrResponse rotateMyApiKey(
            @ContextValue(name = "authContext", required = false) AuthContext auth
    ) {
        return authService.rotateMyApiKey(safeAuth(auth));
    }
}