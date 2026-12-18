package com.idfinance.bff.exchange;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ExchangeSchemaTest {

    @Test
    void tradeKindUsesTheSameValuesAsExchangeEvents() throws IOException {
        try (InputStream schemaFile = getClass().getResourceAsStream("/graphql/exchange.graphqls")) {
            assertThat(schemaFile).isNotNull();
            String schema = new String(schemaFile.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(schema).containsPattern("enum TradeKind\\s*\\{\\s*MATCH\\s+DELISTING_SETTLEMENT\\s*\\}");
        }
    }
}
