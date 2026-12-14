package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.exchange.client.ExchangeClient;
import com.idfinance.bff.exchange.dto.auth.*;
import com.idfinance.bff.exchange.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DefaultAuthService implements AuthService {

    private final ExchangeClient exchangeClient;

    @Override
    public AuthResponse login(String email, String password) {
        return exchangeClient.login(new LoginRequest(email, password));
    }

    @Override
    public RegisterResponse register(String email, String password, String displayName) {
        return exchangeClient.register(new RegisterRequest(email, password, displayName));
    }

    @Override
    public AuthResponse confirmEmail(String token) {
        return exchangeClient.confirmEmail(new ConfirmEmailRequest(token));
    }

    @Override
    public AuthResponse confirmEmailByLink(String token) {
        return exchangeClient.confirmEmailByLink(token);
    }

    @Override
    public boolean resendVerification(String email) {
        exchangeClient.resendVerification(email);
        return true;
    }
}