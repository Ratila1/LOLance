package com.idfinance.bff.exchange.dto.auth;

public record RegisterRequest(String email, String password, String displayName) {}