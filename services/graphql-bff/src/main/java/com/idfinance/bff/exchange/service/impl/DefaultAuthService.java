package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import com.idfinance.bff.exchange.client.AuthClient;
import com.idfinance.bff.exchange.dto.auth.*;
import com.idfinance.bff.exchange.service.AuthService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DefaultAuthService implements AuthService {

    private final AuthClient authClient;
    private final ExchangeRequestValidator validator;

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public AuthResponse login(LoginRequest request) {
        validator.validateLogin(request);
        return authClient.login(request);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public RegisterResponse register(RegisterRequest request) {
        validator.validateRegister(request);
        return authClient.register(request);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public AuthResponse confirmEmail(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("token is required");
        }
        return authClient.confirmEmail(new ConfirmEmailRequest(token));
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public AuthResponse confirmEmailByLink(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("token is required");
        }
        return authClient.confirmEmailByLink(token);
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public boolean resendVerification(String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("email is required");
        }
        authClient.resendVerification(email);
        return true;
    }

    @Override
    @CircuitBreaker(name = "exchange-service")
    @Retry(name = "exchange-service")
    public ApiKeyResponse rotateMyApiKey(AuthContext auth) {
        return authClient.rotateMyApiKey(auth.normalizedBearer(), auth.apiKey());
    }
}
