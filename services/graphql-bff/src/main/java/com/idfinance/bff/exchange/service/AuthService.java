package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.dto.auth.ApiKeyResponse;
import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.exchange.dto.auth.AuthResponse;
import com.idfinance.bff.exchange.dto.auth.LoginRequest;
import com.idfinance.bff.exchange.dto.auth.RegisterRequest;
import com.idfinance.bff.exchange.dto.auth.RegisterResponse;

public interface AuthService {
    AuthResponse login(LoginRequest request);

    RegisterResponse register(RegisterRequest request);

    AuthResponse confirmEmail(String token);

    AuthResponse confirmEmailByLink(String token);

    boolean resendVerification(String email);

    ApiKeyResponse rotateMyApiKey(AuthContext auth);
}
