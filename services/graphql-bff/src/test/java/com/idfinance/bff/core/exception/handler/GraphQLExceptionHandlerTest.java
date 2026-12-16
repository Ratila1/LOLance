package com.idfinance.bff.core.exception.handler;

import com.idfinance.bff.core.exception.ExchangeApiException;
import graphql.ErrorType;
import graphql.GraphQLError;
import graphql.execution.ExecutionStepInfo;
import graphql.execution.ResultPath;
import graphql.language.Field;
import graphql.language.SourceLocation;
import graphql.schema.DataFetchingEnvironment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.reactive.function.client.WebClientRequestException;

import java.net.ConnectException;
import java.net.URI;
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
        when(stepInfo.getPath()).thenReturn(ResultPath.rootPath());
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
    void transportFailureMapsToSafeUpstreamError() {
        WebClientRequestException ex = new WebClientRequestException(
                new ConnectException("Connection refused"),
                HttpMethod.GET,
                URI.create("http://internal-secret-host:8082/api/memes"),
                new HttpHeaders()
        );

        GraphQLError error = handler.resolveToSingleError(ex, env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream service is unavailable");
        assertThat(error.getMessage()).doesNotContain("internal-secret-host");
        assertThat(error.getExtensions()).containsEntry("code", "UPSTREAM_UNAVAILABLE");
    }

    @Test
    void timeoutMapsToSafeUpstreamTimeoutError() {
        GraphQLError error = handler.resolveToSingleError(
                new TimeoutException("request to internal-secret-host timed out"), env);

        assertThat(error).isNotNull();
        assertThat(error.getErrorType()).isEqualTo(ErrorType.DataFetchingException);
        assertThat(error.getMessage()).isEqualTo("Upstream request timed out");
        assertThat(error.getExtensions()).containsEntry("code", "UPSTREAM_TIMEOUT");
    }
}
