package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.auth.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

@HttpExchange
public interface AuthClient {
    @PostExchange("/api/auth/register")
    RegisterResponse register(@RequestBody RegisterRequest request);

    @PostExchange("/api/auth/login")
    AuthResponse login(@RequestBody LoginRequest request);

    @PostExchange("/api/auth/confirm")
    AuthResponse confirmEmail(@RequestBody ConfirmEmailRequest request);

    @GetExchange("/api/auth/confirm")
    AuthResponse confirmEmailByLink(@RequestParam("token") String token);

    @PostExchange("/api/auth/resend-verification")
    ResponseEntity<Void> resendVerification(@RequestParam("email") String email);

    @PostExchange("/api/me/api-key/rotate")
    ApiKeyResponse rotateMyApiKey(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );
}