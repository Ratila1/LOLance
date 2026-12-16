package io.lolance.exchange.api.dto;

import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.domain.enums.OrderType;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ExchangeDtosTest {
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void limitOrder_requiresPositivePrice() {
        ExchangeDtos.PlaceOrderRequest req = new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 10, null);
        assertThat(validator.validate(req)).isNotEmpty();
    }

    @Test
    void marketOrder_rejectsPrice() {
        ExchangeDtos.PlaceOrderRequest req = new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.MARKET, 10, 100L);
        assertThat(validator.validate(req)).isNotEmpty();
    }

    @Test
    void validLimitAndMarketPass() {
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 10, 100L))).isEmpty();
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.SELL, OrderType.MARKET, 1, null))).isEmpty();
    }

    @Test
    void rejectsInvalidTickerAndQuantity() {
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest("pepe", OrderSide.BUY, OrderType.LIMIT, 1, 100L))).isNotEmpty();
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest("P", OrderSide.BUY, OrderType.LIMIT, 1, 100L))).isNotEmpty();
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 0, 100L))).isNotEmpty();
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest("PEPE", OrderSide.BUY, OrderType.LIMIT, 10001, 100L))).isNotEmpty();
    }

    @Test
    void rejectsPriceMinorAboveMax() {
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest(
                "PEPE", OrderSide.BUY, OrderType.LIMIT, 1, Long.MAX_VALUE / 2))).isNotEmpty();
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest(
                "PEPE", OrderSide.BUY, OrderType.LIMIT, 1, 1_000_000_000_001L))).isNotEmpty();
        assertThat(validator.validate(new ExchangeDtos.PlaceOrderRequest(
                "PEPE", OrderSide.BUY, OrderType.LIMIT, 1, 1_000_000_000_000L))).isEmpty();
    }
}
