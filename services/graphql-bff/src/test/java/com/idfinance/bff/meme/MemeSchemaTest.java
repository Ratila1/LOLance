package com.idfinance.bff.meme;

import graphql.scalars.ExtendedScalars;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLSchema;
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

import static org.assertj.core.api.Assertions.assertThat;

class MemeSchemaTest {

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

    @Test
    void schemaLoadsAndExposesMemeOperations() throws Exception {
        GraphQLSchema schema = loadSchema();
        var query = schema.getQueryType().getFieldDefinition("memes");
        assertThat(query).isNotNull();
        assertThat(query.getArguments())
                .extracting(GraphQLArgument::getName)
                .containsExactly("tags", "page", "size", "sort");
        assertThat(schema.getQueryType().getFieldDefinition("meme")).isNotNull();
        assertThat(schema.getQueryType().getFieldDefinition("memesBatch")).isNotNull();
        assertThat(schema.getQueryType().getFieldDefinition("memeDetail")).isNotNull();
        assertThat(schema.getQueryType().getFieldDefinition("memeAnalytics")).isNotNull();
        assertThat(schema.getQueryType().getFieldDefinition("memeVirality")).isNotNull();
        assertThat(schema.getQueryType().getFieldDefinition("news")).isNotNull();
        assertThat(schema.getQueryType().getFieldDefinition("searchMemes")).isNotNull();

        var mutation = schema.getMutationType();
        assertThat(mutation.getFieldDefinition("createMeme")).isNotNull();
        assertThat(mutation.getFieldDefinition("archiveMeme")).isNotNull();
        assertThat(mutation.getFieldDefinition("recordMemeReactions")).isNotNull();
        assertThat(mutation.getFieldDefinition("publishMemeReaction")).isNotNull();
        assertThat(mutation.getFieldDefinition("syncNews")).isNotNull();
        assertThat(mutation.getFieldDefinition("syncStarterMemes")).isNotNull();
        assertThat(mutation.getFieldDefinition("delistMeme")).isNotNull();
    }

    @Test
    void memeEnumsMatchContract() throws Exception {
        GraphQLSchema schema = loadSchema();
        assertThat(schema.getType("MemeSource")).isNotNull();
        assertThat(schema.getType("TrendPhase")).isNotNull();
        assertThat(schema.getType("MemeStatus")).isNotNull();
        assertThat(schema.getType("ForecastDirection")).isNotNull();
        assertThat(schema.getType("NewsType")).isNotNull();
        assertThat(schema.getType("ReactionType")).isNotNull();
    }
}
