package com.lolance.memeservice.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.URI;
import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final URI ABOUT_BLANK = URI.create("about:blank");

    @ExceptionHandler(MemeNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleNotFound(MemeNotFoundException ex, HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "MEME_NOT_FOUND", ex.getMessage(), request);
    }

    @ExceptionHandler(DuplicateMemeException.class)
    public ResponseEntity<ProblemDetail> handleDuplicate(DuplicateMemeException ex, HttpServletRequest request) {
        return problem(HttpStatus.CONFLICT, "DUPLICATE_MEME", ex.getMessage(), request);
    }

    @ExceptionHandler(MemeDelistedException.class)
    public ResponseEntity<ProblemDetail> handleDelisted(MemeDelistedException ex, HttpServletRequest request) {
        return problem(HttpStatus.CONFLICT, "MEME_DELISTED", ex.getMessage(), request);
    }

    @ExceptionHandler(MemeStorageException.class)
    public ResponseEntity<ProblemDetail> handleStorageError(MemeStorageException ex, HttpServletRequest request) {
        log.error("Meme storage failure on path={}", request.getRequestURI(), ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "Failed to process meme media", request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
            .map(this::formatFieldError)
            .collect(Collectors.joining("; "));
        if (detail.isBlank()) {
            detail = "Request validation failed";
        }
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION", detail, request);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
        String detail = ex.getConstraintViolations().stream()
            .map(v -> v.getPropertyPath() + ": " + v.getMessage())
            .collect(Collectors.joining("; "));
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION", detail.isBlank() ? "Request validation failed" : detail, request);
    }

    @ExceptionHandler({
        MissingRequestHeaderException.class,
        MissingServletRequestParameterException.class,
        MethodArgumentTypeMismatchException.class,
        HttpMessageNotReadableException.class,
        IllegalArgumentException.class
    })
    public ResponseEntity<ProblemDetail> handleBadRequest(Exception ex, HttpServletRequest request) {
        String detail = switch (ex) {
            case MissingRequestHeaderException e -> "Missing required header: " + e.getHeaderName();
            case MissingServletRequestParameterException e -> "Missing required parameter: " + e.getParameterName();
            case MethodArgumentTypeMismatchException e -> "Invalid parameter: " + e.getName();
            case HttpMessageNotReadableException e -> "Malformed request body";
            case IllegalArgumentException e -> e.getMessage();
            default -> "Bad request";
        };
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION", detail, request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return problem(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "Method not supported", request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleResourceNotFound(NoResourceFoundException ex, HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unexpected error on path={}", request.getRequestURI(), ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected error", request);
    }

    private ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, String detail, HttpServletRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(status.getReasonPhrase());
        pd.setType(ABOUT_BLANK);
        pd.setProperty("code", code);
        pd.setProperty("traceId", traceId());
        pd.setInstance(URI.create(request.getRequestURI()));
        return ResponseEntity.status(status)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(pd);
    }

    private String formatFieldError(FieldError error) {
        if (error.getDefaultMessage() == null || error.getDefaultMessage().isBlank()) {
            return error.getField() + " is invalid";
        }
        String msg = error.getDefaultMessage();
        if (msg.toLowerCase().contains(error.getField().toLowerCase())) {
            return msg;
        }
        return error.getField() + ": " + msg;
    }

    private String traceId() {
        String traceId = MDC.get("traceId");
        return traceId == null ? "" : traceId;
    }
}
