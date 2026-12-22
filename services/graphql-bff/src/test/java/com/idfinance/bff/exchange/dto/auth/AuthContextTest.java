package com.idfinance.bff.exchange.dto.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AuthContextTest {

    @Test
    void preservesAuthorizationHeaderAsProvided() {
        assertThat(new AuthContext("Bearer token", null).normalizedBearer()).isEqualTo("Bearer token");
        assertThat(new AuthContext("Basic dXNlcjpwYXNz", null).normalizedBearer())
                .isEqualTo("Basic dXNlcjpwYXNz");
        assertThat(new AuthContext("raw-token", null).normalizedBearer()).isEqualTo("raw-token");
    }

    @Test
    void returnsNullForMissingOrBlankBearerToken() {
        assertThat(new AuthContext(null, null).normalizedBearer()).isNull();
        assertThat(new AuthContext("   ", null).normalizedBearer()).isNull();
    }
}
