package com.idfinance.bff.exchange.dto.auth;

public record RegisterInput(String email, String password, String displayName) {
}