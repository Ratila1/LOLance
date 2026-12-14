package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.auth.AuthResponse;
import com.idfinance.bff.exchange.dto.auth.RegisterResponse;

public interface AuthService {
    AuthResponse login(String email, String password);

    RegisterResponse register(String email, String password, String displayName);

    AuthResponse confirmEmail(String token);

    AuthResponse confirmEmailByLink(String token);

    boolean resendVerification(String email);

    ApiKeyResponse rotateMyApiKey(AuthContext auth);
}