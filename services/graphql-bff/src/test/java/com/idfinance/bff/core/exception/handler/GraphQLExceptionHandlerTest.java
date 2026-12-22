package com.idfinance.bff.core.exception.handler;

import com.idfinance.bff.core.exception.ExchangeApiException;
import com.idfinance.bff.core.exception.TransientUpstreamException;
import graphql.ErrorType;
import graphql.GraphQLError;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.language.Field;
import graphql.language.SourceLocation;
import graphql.schema.DataFetchingEnvironment;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.client.ResourceAccessException;

import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GraphQLExceptionHandlerTest {

    private GraphQLExceptionHandler handler;
    private DataFetchingEnvironment env;

    @BeforeEach
    void setUp() {
        handler = new GraphQLExceptionHandler();
        env = mock(DataFetchingEnvironment.class);
        ExecutionStepInfo stepInfo = mock(ExecutionStepInfo.class);
        when(stepInfo.getPath()).thenReturn(ResultPath.parse("/memes"));
        when(env.getExecutionStepInfo()).thenReturn(stepInfo);
        Field field = mock(Field.class);
        when(field.getSourceLocation()).thenReturn(new SourceLocation(1, 1));
        when(env.getField()).thenReturn(field);
    }

    @Test
    void bindExceptionMapsToValidationErrorWithSafeMessage() {
        BindException bindEx = new BindException(new Object(), "id");
        bindEx.addError(new FieldError(
                "id", "$", "not-a-uuid", false, new String[0], new Object[0], "Failed"));

        GraphQLError error = handler.resolveToSingleError(bindEx, env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.ValidationError);
        assertThat(error.getMessage()).isEqualTo("Invalid value for argument 'id'");
    }

    @Test
    void nestedBindExceptionUsesFieldName() {
        BindException bindEx = new BindException(new Object(), "input");
        bindEx.addError(new FieldError(
                "input", "views", "bad", false, new String[0], new Object[0], "Failed"));

        GraphQLError error = handler.resolveToSingleError(bindEx, env);

        assertThat(error.getErrorType()).isEqualTo(ErrorType.ValidationError);
        assertThat(error.getMessage()).isEqualTo("Invalid value for argument 'views'");
    }

    @Test
    void adminTokenErrorMapsToExecutionAborted() {
        ExchangeApiException ex = new ExchangeApiException(
                401, "UNAUTHORIZED", "Admin token is required", null, null, null);

        GraphQLError error = handler.resolveToSingleError(ex, env);

        assertThat(error.getErrorType()).isEqualTo(ErrorType.ExecutionAborted);
        assertThat(error.getMessage()).isEqualTo("Admin token is required");
        assertThat(error.getExtensions()).containsEntry("httpStatus", 401);
    }

    @Test
    void badRequestErrorMappingAndExtensionsStayUnchanged() {
        ExchangeApiException ex = new ExchangeApiException(
                400, "BAD_REQUEST", "Invalid ticker", "Ticker must not be blank",
                "trace-4xx", new HttpHeaders());

        GraphQLError error = handler.resolveToSingleError(ex, env);

        assertThat(error.getErrorType()).isEqualTo(ErrorType.ValidationError);
        assertThat(error.getMessage()).isEqualTo("Ticker must not be blank");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Invalid ticker")
                .containsEntry("status", 400)
                .containsEntry("detail", "Ticker must not be blank")
                .containsEntry("httpStatus", 400)
                .containsEntry("code", "BAD_REQUEST")
                .containsEntry("traceId", "trace-4xx");
        assertThat(error.getPath()).containsExactly("memes");
        assertThat(error.getLocations()).singleElement().satisfies(location -> {
            assertThat(location.getLine()).isEqualTo(1);
            assertThat(location.getColumn()).isEqualTo(1);
        });
    }

    @Test
    void transientTimeoutMapsToStructuredGraphQLError() {
        TransientUpstreamException ex = TransientUpstreamException.timeout(
                "trace-timeout", new TimeoutException("internal-secret-host timed out"));

        GraphQLError error = handler.resolveToSingleError(ex, env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream request timed out");
        assertThat(error.getMessage()).doesNotContain("internal-secret-host");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Gateway Timeout")
                .containsEntry("status", 504)
                .containsEntry("detail", "Upstream request timed out")
                .containsEntry("code", "UPSTREAM_TIMEOUT")
                .containsEntry("httpStatus", 504)
                .containsEntry("traceId", "trace-timeout");
        assertThat(error.getPath()).containsExactly("memes");
        assertThat(error.getLocations()).singleElement().satisfies(location -> {
            assertThat(location.getLine()).isEqualTo(1);
            assertThat(location.getColumn()).isEqualTo(1);
        });
    }

    @Test
    void upstream5xxProblemDetailsAreSanitized() {
        ExchangeApiException ex = new ExchangeApiException(
                502, "STORAGE_ERROR", "Upstream failure", "Upstream database unavailable",
                "trace-5xx", new HttpHeaders(), "https://errors.example.com/upstream-failure", "/api/memes/STONKS");

        GraphQLError error = handler.resolveToSingleError(ex, env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream service is unavailable");
        assertThat(error.getMessage()).doesNotContain("database");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Service Unavailable")
                .containsEntry("status", 503)
                .containsEntry("detail", "Upstream service is unavailable")
                .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                .containsEntry("httpStatus", 503)
                .containsEntry("traceId", "trace-5xx")
                .doesNotContainKey("instance")
                .doesNotContainValue("Upstream database unavailable")
                .doesNotContainValue("https://errors.example.com/upstream-failure");
        assertThat(error.getPath()).containsExactly("memes");
    }

    @Test
    void validationErrorsIncludeProblemDetailsExtensions() {
        GraphQLError error = handler.resolveToSingleError(new IllegalArgumentException("bad input"), env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.ValidationError);
        assertThat(error.getMessage()).isEqualTo("bad input");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Bad Request")
                .containsEntry("status", 400)
                .containsEntry("detail", "bad input")
                .containsEntry("httpStatus", 400)
                .containsEntry("code", "VALIDATION");
    }

    @Test
    void unexpectedErrorsBecomeSafeProblemDetails() {
        GraphQLError error = handler.resolveToSingleError(new IllegalStateException("secret internal detail"), env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Internal server error");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Internal Server Error")
                .containsEntry("status", 500)
                .containsEntry("detail", "Internal server error")
                .containsEntry("httpStatus", 500)
                .containsEntry("code", "INTERNAL_ERROR");
        assertThat(error.getExtensions().toString()).doesNotContain("secret internal detail");
    }

    @Test
    void circuitOpenMapsToSafeUnavailableGraphQLError() {
        GraphQLError error = handler.resolveToSingleError(callNotPermitted(), env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream service is unavailable");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Service Unavailable")
                .containsEntry("status", 503)
                .containsEntry("detail", "Upstream service is unavailable")
                .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                .containsEntry("httpStatus", 503);
        assertThat(error.getPath()).containsExactly("memes");
        assertThat(error.getLocations()).singleElement().satisfies(location -> {
            assertThat(location.getLine()).isEqualTo(1);
            assertThat(location.getColumn()).isEqualTo(1);
        });
    }

    @Test
    void wrappedCircuitOpenMapsToSafeUnavailableGraphQLError() {
        RuntimeException wrapper = new RuntimeException("wrapped", callNotPermitted());

        GraphQLError error = handler.resolveToSingleError(wrapper, env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream service is unavailable");
        assertThat(error.getExtensions())
                .containsEntry("status", 503)
                .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                .containsEntry("httpStatus", 503);
    }

    @Test
    void transportFailureMapsToSafeUpstreamError() {
        ResourceAccessException ex = new ResourceAccessException(
                "I/O error on GET request for \"http://internal-secret-host:8082/api/memes\": Connection refused",
                new ConnectException("Connection refused")
        );

        GraphQLError error = handler.resolveToSingleError(ex, env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream service is unavailable");
        assertThat(error.getMessage()).doesNotContain("internal-secret-host");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Service Unavailable")
                .containsEntry("status", 503)
                .containsEntry("detail", "Upstream service is unavailable")
                .containsEntry("code", "UPSTREAM_UNAVAILABLE")
                .containsEntry("httpStatus", 503);
    }

    @Test
    void timeoutMapsToSafeUpstreamTimeoutError() {
        GraphQLError error = handler.resolveToSingleError(
                new TimeoutException("request to internal-secret-host timed out"), env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream request timed out");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Gateway Timeout")
                .containsEntry("status", 504)
                .containsEntry("detail", "Upstream request timed out")
                .containsEntry("code", "UPSTREAM_TIMEOUT")
                .containsEntry("httpStatus", 504);
    }

    @Test
    void restClientTimeoutMapsToSafeUpstreamTimeoutError() {
        ResourceAccessException ex = new ResourceAccessException(
                "I/O error on GET request for \"http://internal-secret-host:8082/api/memes\": timed out",
                new HttpTimeoutException("request timed out")
        );

        GraphQLError error = handler.resolveToSingleError(ex, env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream request timed out");
        assertThat(error.getMessage()).doesNotContain("internal-secret-host");
        assertThat(error.getExtensions())
                .containsEntry("type", "about:blank")
                .containsEntry("title", "Gateway Timeout")
                .containsEntry("status", 504)
                .containsEntry("detail", "Upstream request timed out")
                .containsEntry("code", "UPSTREAM_TIMEOUT")
                .containsEntry("httpStatus", 504);
    }

    private CallNotPermittedException callNotPermitted() {
        CircuitBreaker circuitBreaker = CircuitBreaker.ofDefaults("upstream");
        circuitBreaker.transitionToOpenState();
        return CallNotPermittedException.createCallNotPermittedException(circuitBreaker);
    }
}
