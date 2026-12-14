package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.auth.*;
import com.idfinance.bff.exchange.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DefaultAuthService implements AuthService {

    private final ExchangeClient exchangeClient;
    private final ExchangeRequestValidator validator;

    @Override
    public AuthResponse login(String email, String password) {
        validator.validateLogin(new LoginInput(email, password));
        return exchangeClient.login(new LoginRequest(email, password));
    }

    @Override
    public RegisterResponse register(String email, String password, String displayName) {
        validator.validateRegister(new RegisterInput(email, password, displayName));
        return exchangeClient.register(new RegisterRequest(email, password, displayName));
    }

    @Override
    public AuthResponse confirmEmail(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("token is required");
        }
        return exchangeClient.confirmEmail(new ConfirmEmailRequest(token));
    }

    @Override
    public AuthResponse confirmEmailByLink(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("token is required");
        }
        return exchangeClient.confirmEmailByLink(token);
    }

    @Override
    public boolean resendVerification(String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("email is required");
        }
        exchangeClient.resendVerification(email);
        return true;
    }

    @Override
    public ApiKeyResponse rotateMyApiKey(AuthContext auth) {
        return exchangeClient.rotateMyApiKey(auth.normalizedBearer(), auth.apiKey());
    }
}