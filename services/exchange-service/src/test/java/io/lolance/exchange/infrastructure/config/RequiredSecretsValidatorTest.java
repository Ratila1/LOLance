package io.lolance.exchange.infrastructure.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequiredSecretsValidatorTest {

    private static final String STRONG_INTERNAL = "test-internal-token-test-token-123456789";
    private static final String STRONG_ADMIN = "test-admin-token-test-token-1234567890";
    private static final String STRONG_JWT = "test-secret-test-secret-test-secret-32";

    @Test
    void strongDistinctSecretsAccepted() {
        var validator = new RequiredSecretsValidator(STRONG_INTERNAL, STRONG_ADMIN, STRONG_JWT);
        assertThatCode(validator::validate).doesNotThrowAnyException();
        assertThatCode(validator::afterSingletonsInstantiated).doesNotThrowAnyException();
    }

    @Test
    void knownDevValuesRejected() {
        assertThatThrownBy(() -> new RequiredSecretsValidator(
                "dev-internal-token", STRONG_ADMIN, STRONG_JWT).validate())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RequiredSecretsValidator(
                STRONG_INTERNAL, "dev-admin-token", STRONG_JWT).validate())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RequiredSecretsValidator(
                STRONG_INTERNAL, STRONG_ADMIN, "change-me-change-me-change-me-change-me-32").validate())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shortAndBlankSecretsRejected() {
        assertThatThrownBy(() -> new RequiredSecretsValidator(
                "short", STRONG_ADMIN, STRONG_JWT).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("internal-token");
        assertThatThrownBy(() -> new RequiredSecretsValidator(
                STRONG_INTERNAL, "", STRONG_JWT).validate())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RequiredSecretsValidator(
                STRONG_INTERNAL, STRONG_ADMIN, "   ").validate())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void equalSecretsRejected() {
        assertThatThrownBy(() -> new RequiredSecretsValidator(
                STRONG_INTERNAL, STRONG_INTERNAL, STRONG_JWT).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("distinct");
        assertThatThrownBy(() -> new RequiredSecretsValidator(
                STRONG_INTERNAL, STRONG_ADMIN, STRONG_ADMIN).validate())
                .isInstanceOf(IllegalStateException.class);
    }
}
