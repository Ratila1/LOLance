package io.lolance.crowdsimulator.api;

import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {
    /** Adds a trace ID and stable error code to Spring MVC problem responses. */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers,
                                                          HttpStatusCode status, WebRequest request) {
        if (body instanceof ProblemDetail error) {
            String trace = MDC.get("traceId");
            error.setProperty("traceId", trace == null ? UUID.randomUUID().toString() : trace);
            error.setProperty("code", status.is4xxClientError() ? "INVALID_REQUEST" : "SERVICE_ERROR");
        }
        return super.createResponseEntity(body, headers, status, request);
    }
}
