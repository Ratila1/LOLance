package com.idfinance.bff.core.validator;

import com.idfinance.bff.core.domain.OrderType;
import com.idfinance.bff.exchange.dto.auth.LoginRequest;
import com.idfinance.bff.exchange.dto.auth.RegisterRequest;
import com.idfinance.bff.exchange.dto.order.PlaceOrderRequest;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
public class ExchangeRequestValidator {

    private static final Pattern TICKER_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9-]{1,15}$");

    public void validateRegister(RegisterRequest input) {
        if (input == null || isBlank(input.email()) || isBlank(input.password()) || isBlank(input.displayName())) {
            throw new IllegalArgumentException("email, password, and displayName are required");
        }
        if (input.password().length() < 8 || input.password().length() > 72) {
            throw new IllegalArgumentException("password length must be between 8 and 72");
        }
        if (input.displayName().length() < 2 || input.displayName().length() > 64) {
            throw new IllegalArgumentException("displayName length must be between 2 and 64");
        }
    }

    public void validateLogin(LoginRequest input) {
        if (input == null || isBlank(input.email()) || isBlank(input.password())) {
            throw new IllegalArgumentException("email and password are required");
        }
    }

    public void validateTicker(String ticker) {
        if (ticker == null || !TICKER_PATTERN.matcher(ticker).matches()) {
            throw new IllegalArgumentException("ticker must match ^[A-Z0-9][A-Z0-9-]{1,15}$");
        }
    }

    public void validatePlaceOrder(PlaceOrderRequest input) {
        if (input == null || input.side() == null || input.type() == null) {
            throw new IllegalArgumentException("ticker, side, type, and quantity are required");
        }
        validateTicker(input.ticker());
        if (input.quantity() < 1 || input.quantity() > 10_000) {
            throw new IllegalArgumentException("quantity must be between 1 and 10000");
        }
        if (input.type() == OrderType.LIMIT) {
            if (input.priceMinor() == null || input.priceMinor() < 1) {
                throw new IllegalArgumentException("priceMinor is required and must be greater than or equal to 1 for LIMIT orders");
            }
        } else if (input.priceMinor() != null) {
            throw new IllegalArgumentException("priceMinor must be null for MARKET orders");
        }
        if (input.idempotencyKey() != null && input.idempotencyKey().length() > 64) {
            throw new IllegalArgumentException("Idempotency-Key length must not exceed 64 characters");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
