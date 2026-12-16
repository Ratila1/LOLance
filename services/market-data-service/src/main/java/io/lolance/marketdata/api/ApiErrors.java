package io.lolance.marketdata.api;

import java.util.UUID;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.reactive.function.client.WebClientException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler({IllegalArgumentException.class, ArithmeticException.class})
    ProblemDetail invalidRequest() {
        return error(400, "INVALID_REQUEST");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail responseError(ResponseStatusException failure) {
        return error(failure.getStatusCode().value(), "REQUEST_FAILED");
    }

    @ExceptionHandler({IllegalStateException.class, WebClientException.class,
            java.util.concurrent.TimeoutException.class})
    ProblemDetail unavailable() {
        return error(503, "SOURCE_UNAVAILABLE");
    }

    private ProblemDetail error(int status, String code) {
        var response = ProblemDetail.forStatus(status);
        response.setProperty("code", code);
        response.setProperty("traceId", UUID.randomUUID().toString());
        return response;
    }
}
