package com.idfinance.bff.core.exception.handler;

import com.idfinance.bff.core.exception.ExchangeApiException;
import graphql.ErrorType;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import jakarta.validation.ConstraintViolationException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.convert.ConversionFailedException;
import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.reactive.function.client.WebClientRequestException;

import java.net.SocketTimeoutException;
import java.util.Map;
import java.util.concurrent.TimeoutException;

@Component
public class GraphQLExceptionHandler extends DataFetcherExceptionResolverAdapter {

    private static final String UPSTREAM_TIMEOUT_CODE = "UPSTREAM_TIMEOUT";
    private static final String UPSTREAM_UNAVAILABLE_CODE = "UPSTREAM_UNAVAILABLE";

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
        if (ex instanceof BindException bindEx) {
            return validationError(bindingMessage(bindEx), env);
        }
        if (ex instanceof TypeMismatchException || ex instanceof ConversionFailedException) {
            return validationError("Invalid argument value", env);
        }
        if (ex instanceof IllegalArgumentException || ex instanceof ConstraintViolationException) {
            return validationError(ex.getMessage(), env);
        }
        if (isTransportFailure(ex)) {
            boolean timedOut = hasTimeoutCause(ex);
            return GraphqlErrorBuilder.newError()
                    .errorType(ErrorType.DataFetchingException)
                    .message(timedOut
                            ? "Upstream request timed out"
                            : "Upstream service is unavailable")
                    .path(env.getExecutionStepInfo().getPath())
                    .location(env.getField().getSourceLocation())
                    .extensions(Map.of("code", timedOut
                            ? UPSTREAM_TIMEOUT_CODE
                            : UPSTREAM_UNAVAILABLE_CODE))
                    .build();
        }
        return null;
    }

    private GraphQLError validationError(String message, DataFetchingEnvironment env) {
        return GraphqlErrorBuilder.newError()
                .errorType(ErrorType.ValidationError)
                .message(message)
                .path(env.getExecutionStepInfo().getPath())
                .location(env.getField().getSourceLocation())
                .build();
    }

    private String bindingMessage(BindException bindEx) {
        String field = bindEx.getFieldErrors().stream()
                .map(FieldError::getField)
                .filter(this::isUsableName)
                .findFirst()
                .map(this::lastPathSegment)
                .orElse(null);
        if (field != null) {
            return "Invalid value for argument '" + field + "'";
        }
        if (isUsableName(bindEx.getObjectName())) {
            return "Invalid value for argument '" + bindEx.getObjectName() + "'";
        }
        return "Invalid argument value";
    }

    private boolean isUsableName(String name) {
        return name != null && !name.isBlank() && !"$".equals(name);
    }

    private String lastPathSegment(String path) {
        int separator = path.lastIndexOf('.');
        return separator >= 0 ? path.substring(separator + 1) : path;
    }

    private boolean isTransportFailure(Throwable ex) {
        return hasCause(ex, WebClientRequestException.class) || hasTimeoutCause(ex);
    }

    private boolean hasTimeoutCause(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof TimeoutException
                    || current instanceof SocketTimeoutException
                    || current instanceof io.netty.handler.timeout.TimeoutException) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }

    private boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
        Throwable current = ex;
        while (current != null) {
            if (type.isInstance(current)) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }

    private ErrorType mapErrorType(int status) {
        return switch (status) {
            case 400, 422 -> ErrorType.ValidationError;
            case 401, 403 -> ErrorType.ExecutionAborted;
            default -> ErrorType.DataFetchingException;
        };
    }
}
