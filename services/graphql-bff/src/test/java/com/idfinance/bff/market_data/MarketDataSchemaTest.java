package com.idfinance.bff.market_data;

import graphql.language.IntValue;
import graphql.language.StringValue;
import graphql.scalars.ExtendedScalars;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLList;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLNonNull;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class MarketDataSchemaTest {

    @Test
    void schemaLoadsAndExposesAllMarketDataQueriesWithArgsAndDefaults() throws Exception {
        GraphQLSchema schema = loadSchema();

        var quotes = query(schema, "marketQuotes");
        assertThat(quotes.getArguments()).isEmpty();
        assertThat(describeType(quotes.getType())).isEqualTo("[MarketQuote!]!");

        var candles = query(schema, "marketCandles");
        assertThat(candles.getArguments()).extracting(GraphQLArgument::getName)
                .containsExactly("ticker", "interval", "from", "to", "limit");
        assertThat(type(candles, "ticker")).isEqualTo("String!");
        assertThat(type(candles, "interval")).isEqualTo("String!");
        assertThat(type(candles, "from")).isEqualTo("String");
        assertThat(type(candles, "to")).isEqualTo("String");
        assertThat(type(candles, "limit")).isEqualTo("Int!");
        assertThat(defaultValue(candles, "interval")).isEqualTo("1m");
        assertThat(defaultValue(candles, "from")).isNull();
        assertThat(defaultValue(candles, "to")).isNull();
        assertThat(defaultValue(candles, "limit")).isEqualTo(100);
        assertThat(describeType(candles.getType())).isEqualTo("[Candle!]!");

        var hype = query(schema, "marketHype");
        assertThat(hype.getArguments()).extracting(GraphQLArgument::getName)
                .containsExactly("ticker", "window");
        assertThat(type(hype, "ticker")).isEqualTo("String!");
        assertThat(type(hype, "window")).isEqualTo("String!");
        assertThat(defaultValue(hype, "window")).isEqualTo("15m");
        assertThat(describeType(hype.getType())).isEqualTo("Hype!");

        var batch = query(schema, "marketHypeBatch");
        assertThat(batch.getArguments()).extracting(GraphQLArgument::getName)
                .containsExactly("tickers", "window");
        assertThat(type(batch, "tickers")).isEqualTo("[String!]!");
        assertThat(type(batch, "window")).isEqualTo("String!");
        assertThat(defaultValue(batch, "window")).isEqualTo("15m");
        assertThat(describeType(batch.getType())).isEqualTo("HypeBatch!");

        var series = query(schema, "marketHypeSeries");
        assertThat(series.getArguments()).extracting(GraphQLArgument::getName)
                .containsExactly("ticker", "window", "step");
        assertThat(type(series, "ticker")).isEqualTo("String!");
        assertThat(type(series, "window")).isEqualTo("String!");
        assertThat(type(series, "step")).isEqualTo("String!");
        assertThat(defaultValue(series, "window")).isEqualTo("1h");
        assertThat(defaultValue(series, "step")).isEqualTo("1m");
        assertThat(describeType(series.getType())).isEqualTo("HypeSeries!");

        var movers = query(schema, "marketTopMovers");
        assertThat(movers.getArguments()).extracting(GraphQLArgument::getName)
                .containsExactly("window", "by", "limit", "offset");
        assertThat(type(movers, "window")).isEqualTo("String!");
        assertThat(type(movers, "by")).isEqualTo("String!");
        assertThat(type(movers, "limit")).isEqualTo("Int!");
        assertThat(type(movers, "offset")).isEqualTo("Int!");
        assertThat(defaultValue(movers, "window")).isEqualTo("15m");
        assertThat(defaultValue(movers, "by")).isEqualTo("price");
        assertThat(defaultValue(movers, "limit")).isEqualTo(10);
        assertThat(defaultValue(movers, "offset")).isEqualTo(0);
        assertThat(describeType(movers.getType())).isEqualTo("Movers!");

        var leaderboard = query(schema, "marketLeaderboard");
        assertThat(leaderboard.getArguments()).extracting(GraphQLArgument::getName)
                .containsExactly("limit");
        assertThat(type(leaderboard, "limit")).isEqualTo("Int!");
        assertThat(defaultValue(leaderboard, "limit")).isEqualTo(50);
        assertThat(describeType(leaderboard.getType())).isEqualTo("Leaderboard!");
    }

    @Test
    void schemaDefinesAllMarketDataTypesWithoutConflictingWithExistingQuote() throws Exception {
        GraphQLSchema schema = loadSchema();

        assertThat(schema.getType("MarketQuote")).isNotNull();
        assertThat(schema.getType("Quote")).isNotNull();
        assertThat(schema.getType("MarketQuote")).isNotSameAs(schema.getType("Quote"));
        assertThat(schema.getType("Candle")).isNotNull();
        assertThat(schema.getType("Hype")).isNotNull();
        assertThat(schema.getType("HypeTotals")).isNotNull();
        assertThat(schema.getType("HypeBatch")).isNotNull();
        assertThat(schema.getType("HypeSeries")).isNotNull();
        assertThat(schema.getType("HypePoint")).isNotNull();
        assertThat(schema.getType("Mover")).isNotNull();
        assertThat(schema.getType("Movers")).isNotNull();
        assertThat(schema.getType("Leaderboard")).isNotNull();
        assertThat(schema.getType("LeaderboardEntry")).isNotNull();

        var quoteType = (graphql.schema.GraphQLObjectType) schema.getType("MarketQuote");
        assertThat(quoteType.getFieldDefinition("ticker")).isNotNull();
        assertThat(describeType(quoteType.getFieldDefinition("lastPriceMinor").getType())).isEqualTo("Long!");
        assertThat(describeType(quoteType.getFieldDefinition("change1mPct").getType())).isEqualTo("Float!");
        assertThat(describeType(quoteType.getFieldDefinition("change15mPct").getType())).isEqualTo("Float!");
        assertThat(describeType(quoteType.getFieldDefinition("volume15m").getType())).isEqualTo("Long!");
        assertThat(describeType(quoteType.getFieldDefinition("asOf").getType())).isEqualTo("String!");

        var hypeType = (graphql.schema.GraphQLObjectType) schema.getType("Hype");
        assertThat(describeType(hypeType.getFieldDefinition("totals").getType())).isEqualTo("HypeTotals!");
        assertThat(describeType(hypeType.getFieldDefinition("index").getType())).isEqualTo("Float!");
        assertThat(describeType(hypeType.getFieldDefinition("eventsCount").getType())).isEqualTo("Long!");

        var batchType = (graphql.schema.GraphQLObjectType) schema.getType("HypeBatch");
        assertThat(describeType(batchType.getFieldDefinition("items").getType())).isEqualTo("[Hype!]!");
        var seriesType = (graphql.schema.GraphQLObjectType) schema.getType("HypeSeries");
        assertThat(describeType(seriesType.getFieldDefinition("points").getType())).isEqualTo("[HypePoint!]!");
        var moversType = (graphql.schema.GraphQLObjectType) schema.getType("Movers");
        assertThat(describeType(moversType.getFieldDefinition("items").getType())).isEqualTo("[Mover!]!");
        var leaderboardType = (graphql.schema.GraphQLObjectType) schema.getType("Leaderboard");
        assertThat(describeType(leaderboardType.getFieldDefinition("entries").getType()))
                .isEqualTo("[LeaderboardEntry!]!");
        var entryType = (graphql.schema.GraphQLObjectType) schema.getType("LeaderboardEntry");
        assertThat(describeType(entryType.getFieldDefinition("rank").getType())).isEqualTo("Int!");
        assertThat(describeType(entryType.getFieldDefinition("playerId").getType())).isEqualTo("ID!");
    }

    private GraphQLFieldDefinition query(GraphQLSchema schema, String name) {
        GraphQLFieldDefinition field = schema.getQueryType().getFieldDefinition(name);
        assertThat(field).as("query field %s", name).isNotNull();
        return field;
    }

    private String type(GraphQLFieldDefinition field, String argumentName) {
        Map<String, GraphQLArgument> arguments = field.getArguments().stream()
                .collect(Collectors.toMap(GraphQLArgument::getName, argument -> argument));
        GraphQLArgument argument = arguments.get(argumentName);
        assertThat(argument).as("argument %s of %s", argumentName, field.getName()).isNotNull();
        return describeType(argument.getType());
    }

    private String describeType(GraphQLType type) {
        if (type instanceof GraphQLNonNull nonNull) {
            return describeType(nonNull.getWrappedType()) + "!";
        }
        if (type instanceof GraphQLList list) {
            return "[" + describeType(list.getWrappedType()) + "]";
        }
        if (type instanceof GraphQLNamedType named) {
            return named.getName();
        }
        return type.toString();
    }

    private Object defaultValue(GraphQLFieldDefinition field, String argumentName) {
        GraphQLArgument argument = field.getArguments().stream()
                .filter(candidate -> candidate.getName().equals(argumentName))
                .findFirst()
                .orElseThrow();
        Object value = argument.getArgumentDefaultValue().getValue();
        if (value instanceof StringValue stringValue) {
            return stringValue.getValue();
        }
        if (value instanceof IntValue intValue) {
            return intValue.getValue().intValue();
        }
        return value;
    }

    private GraphQLSchema loadSchema() throws Exception {
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath:graphql/**/*.graphqls");
        assertThat(resources).isNotEmpty();

        TypeDefinitionRegistry registry = new TypeDefinitionRegistry();
        SchemaParser parser = new SchemaParser();
        for (Resource resource : resources) {
            try (InputStream input = resource.getInputStream()) {
                String sdl = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                registry.merge(parser.parse(sdl));
            }
        }
        RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring()
                .scalar(ExtendedScalars.GraphQLLong)
                .build();
        return new SchemaGenerator().makeExecutableSchema(registry, wiring);
    }
}
