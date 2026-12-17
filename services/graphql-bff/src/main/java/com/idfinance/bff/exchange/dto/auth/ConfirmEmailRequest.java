package com.idfinance.bff.exchange.dto.auth;

public record ConfirmEmailRequest(String email, String code) {}