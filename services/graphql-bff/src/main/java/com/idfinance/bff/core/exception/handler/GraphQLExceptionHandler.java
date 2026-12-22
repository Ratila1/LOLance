package com.idfinance.bff.core.exception.handler;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import graphql.ErrorType;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.convert.ConversionFailedException;
import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.client.ResourceAccessException;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import static com.idfinance.bff.core.util.ApiExtensionBuilder.buildProblemDetails;

@Component
public class GraphQLExceptionHandler extends DataFetcherExceptionResolverAdapter {

    private static final String UPSTREAM_TIMEOUT_CODE = TransientUpstreamException.UPSTREAM_TIMEOUT_CODE;
    private static final String UPSTREAM_UNAVAILABLE_CODE = TransientUpstreamException.UPSTREAM_UNAVAILABLE_CODE;

    @Override
    protected GraphQLError resolveToSingleError(Throwable ex, DataFetchingEnvironment env) {
        if (ex instanceof ExchangeApiException apiEx) {
            if (apiEx.getStatus() >= 500) {
                return graphQlError(
                        ErrorType.DataFetchingException,
                        TransientUpstreamException.UNAVAILABLE_MESSAGE,
                        problemExtensions(
                                TransientUpstreamException.UNAVAILABLE_TITLE,
                                TransientUpstreamException.UNAVAILABLE_STATUS,
                                TransientUpstreamException.UNAVAILABLE_MESSAGE,
                                UPSTREAM_UNAVAILABLE_CODE,
                                apiEx.getTraceId()
                        ),
                        env
                );
            }
            return graphQlError(
                    mapErrorType(apiEx.getStatus()),
                    apiEx.getMessage(),
                    apiEx.getExtensions(),
                    env
            );
        }
        if (ex instanceof TransientUpstreamException transientEx) {
            return graphQlError(
                    ErrorType.DataFetchingException,
                    transientEx.getMessage(),
                    transientEx.getExtensions(),
                    env
            );
        }
        if (hasCause(ex, CallNotPermittedException.class)) {
            return graphQlError(
                    ErrorType.DataFetchingException,
                    TransientUpstreamException.UNAVAILABLE_MESSAGE,
                    problemExtensions(
                            TransientUpstreamException.UNAVAILABLE_TITLE,
                            TransientUpstreamException.UNAVAILABLE_STATUS,
                            TransientUpstreamException.UNAVAILABLE_MESSAGE,
                            UPSTREAM_UNAVAILABLE_CODE,
                            null
                    ),
                    env
            );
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
            String message = timedOut
                    ? TransientUpstreamException.TIMEOUT_MESSAGE
                    : TransientUpstreamException.UNAVAILABLE_MESSAGE;
            return graphQlError(
                    ErrorType.DataFetchingException,
                    message,
                    problemExtensions(
                            timedOut
                                    ? TransientUpstreamException.TIMEOUT_TITLE
                                    : TransientUpstreamException.UNAVAILABLE_TITLE,
                            timedOut
                                    ? TransientUpstreamException.TIMEOUT_STATUS
                                    : TransientUpstreamException.UNAVAILABLE_STATUS,
                            message,
                            timedOut ? UPSTREAM_TIMEOUT_CODE : UPSTREAM_UNAVAILABLE_CODE,
                            null
                    ),
                    env
            );
        }
        return graphQlError(
                ErrorType.DataFetchingException,
                "Internal server error",
                problemExtensions("Internal Server Error", 500, "Internal server error", "INTERNAL_ERROR", null),
                env
        );
    }

    private GraphQLError validationError(String message, DataFetchingEnvironment env) {
        return graphQlError(
                ErrorType.ValidationError,
                message,
                problemExtensions("Bad Request", 400, message, "VALIDATION", null),
                env
        );
    }

    private Map<String, Object> problemExtensions(
            String title,
            int status,
            String detail,
            String code,
            String traceId
    ) {
        return buildProblemDetails(null, title, status, detail, null, code, traceId, null);
    }

    private GraphQLError graphQlError(
            ErrorType errorType,
            String message,
            Map<String, Object> extensions,
            DataFetchingEnvironment env
    ) {
        return GraphqlErrorBuilder.newError()
                .errorType(errorType)
                .message(message)
                .path(env.getExecutionStepInfo().getPath())
                .location(env.getField().getSourceLocation())
                .extensions(extensions)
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
        return hasCause(ex, ResourceAccessException.class) || hasTimeoutCause(ex);
    }

    private boolean hasTimeoutCause(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof TimeoutException
                    || current instanceof SocketTimeoutException
                    || current instanceof HttpTimeoutException) {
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
