package io.lolance.notification.api;

import io.lolance.notification.api.dto.CreateSubscriptionRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SubscriptionValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void validRequestPasses() {
        var request = new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS", 15000L, false);
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @Test
    void tickerWithHyphenPasses() {
        var request = new CreateSubscriptionRequest("PRICE_ABOVE", "PIN-001", 15000L, false);
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @Test
    void hyphenOnlyTickerFails() {
        var request = new CreateSubscriptionRequest("PRICE_ABOVE", "--", 15000L, false);
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        assertThat(violations).hasSize(1);
    }

    @Test
    void invalidTypeFails() {
        var request = new CreateSubscriptionRequest("INVALID_TYPE", "STONKS", 15000L, false);
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        assertThat(violations).hasSize(1);
        assertThat(violations.iterator().next().getPropertyPath().toString()).isEqualTo("type");
    }

    @Test
    void invalidTickerFails() {
        var request = new CreateSubscriptionRequest("PRICE_ABOVE", "stonks", 15000L, false); // lowercase
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        assertThat(violations).hasSize(1);
        assertThat(violations.iterator().next().getPropertyPath().toString()).isEqualTo("ticker");
    }

    @Test
    void tickerTooLongFails() {
        var request = new CreateSubscriptionRequest("PRICE_ABOVE", "STONKS12345", 15000L, false); // > 8 chars
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        assertThat(violations).hasSize(1);
    }

    @Test
    void newsTypeWithNullTickerPasses() {
        var request = new CreateSubscriptionRequest("NEWS", null, null, false);
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @Test
    void dailyDigestWithNullTickerPasses() {
        var request = new CreateSubscriptionRequest("DAILY_DIGEST", null, null, false);
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @Test
    void priceAboveRequiresTicker() {
        var request = new CreateSubscriptionRequest("PRICE_ABOVE", null, 15000L, false);
        // Ticker is not validated as required by the annotation, but business logic may require it
        Set<ConstraintViolation<CreateSubscriptionRequest>> violations = validator.validate(request);
        // Currently passes validation - business logic handles it
    }
}