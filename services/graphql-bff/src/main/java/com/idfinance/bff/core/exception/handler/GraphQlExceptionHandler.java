package com.idfinance.bff.core.exception.handler;

import com.idfinance.bff.core.exception.ExchangeApiException;
import graphql.ErrorType;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import jakarta.validation.ConstraintViolationException;
import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter;
import org.springframework.stereotype.Component;

@Component
public class GraphQlExceptionHandler extends DataFetcherExceptionResolverAdapter {

    @Override
    protected GraphQLError resolveToSingleError(Throwable ex, DataFetchingEnvironment env) {
        if (ex instanceof ExchangeApiException apiEx) {
            return GraphqlErrorBuilder.newError()
                    .errorType(mapErrorType(apiEx.getStatus()))
                    .message(apiEx.getMessage())
                    .path(env.getExecutionStepInfo().getPath())
                    .location(env.getField().getSourceLocation())
                    .extensions(apiEx.getExtensions())
                    .build();
        }
        if (ex instanceof IllegalArgumentException || ex instanceof ConstraintViolationException) {
            return GraphqlErrorBuilder.newError()
                    .errorType(ErrorType.ValidationError)
                    .message(ex.getMessage())
                    .path(env.getExecutionStepInfo().getPath())
                    .location(env.getField().getSourceLocation())
                    .build();
        }
        return null;
    }

    private ErrorType mapErrorType(int status) {
        return switch (status) {
            case 400, 422 -> ErrorType.ValidationError;
            case 401, 403 -> ErrorType.ExecutionAborted;
            default -> ErrorType.DataFetchingException;
        };
    }
}
