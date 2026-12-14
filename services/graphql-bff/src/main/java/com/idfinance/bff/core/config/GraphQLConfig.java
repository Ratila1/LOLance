package com.idfinance.bff.core.config;

import graphql.GraphQLContext;
import graphql.execution.CoercedVariables;
import graphql.language.IntValue;
import graphql.language.StringValue;
import graphql.language.Value;
import graphql.schema.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;

import java.math.BigInteger;
import java.util.Locale;

@Configuration
public class GraphQLConfig {

    @Bean
    public RuntimeWiringConfigurer runtimeWiringConfigurer() {
        GraphQLScalarType longScalar = GraphQLScalarType.newScalar()
                .name("Long")
                .description("64-bit signed integer")
                .coercing(new Coercing<Long, Long>() {
                    @Override
                    public Long serialize(Object dataFetcherResult, GraphQLContext graphQLContext, Locale locale) {
                        if (dataFetcherResult instanceof Long l) {
                            return l;
                        }
                        if (dataFetcherResult instanceof Number n) {
                            return n.longValue();
                        }
                        if (dataFetcherResult instanceof String s) {
                            try {
                                return Long.parseLong(s);
                            } catch (NumberFormatException ex) {
                                throw new CoercingSerializeException("Invalid Long value: " + s, ex);
                            }
                        }
                        throw new CoercingSerializeException("Expected Long or Number, got: " + dataFetcherResult);
                    }

                    @Override
                    public Long parseValue(Object input, GraphQLContext graphQLContext, Locale locale) {
                        if (input instanceof Long l) {
                            return l;
                        }
                        if (input instanceof Integer i) {
                            return i.longValue();
                        }
                        if (input instanceof BigInteger bi) {
                            return bi.longValueExact();
                        }
                        if (input instanceof String s) {
                            try {
                                return Long.parseLong(s);
                            } catch (NumberFormatException ex) {
                                throw new CoercingParseValueException("Invalid Long value: " + s, ex);
                            }
                        }
                        throw new CoercingParseValueException("Expected Long input, got: " + input);
                    }

                    @Override
                    public Long parseLiteral(Value<?> input, CoercedVariables variables, GraphQLContext graphQLContext, Locale locale) {
                        if (input instanceof IntValue intValue) {
                            return intValue.getValue().longValueExact();
                        }
                        if (input instanceof StringValue stringValue) {
                            try {
                                return Long.parseLong(stringValue.getValue());
                            } catch (NumberFormatException ex) {
                                throw new CoercingParseLiteralException("Invalid Long literal: " + stringValue.getValue(), ex);
                            }
                        }
                        throw new CoercingParseLiteralException("Expected IntValue or StringValue for Long");
                    }
                })
                .build();

        return wiringBuilder -> wiringBuilder.scalar(longScalar);
    }
}