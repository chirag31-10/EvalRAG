package com.evalrag.common.exception;

import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;
import java.time.Instant;

/**
 * Centralised exception → HTTP response mapping.
 *
 * <p>Uses RFC 7807 {@link ProblemDetail} (natively supported since Spring 6)
 * so every error response has a consistent, machine-readable structure:
 * <pre>
 * {
 *   "type": "https://evalrag.dev/errors/not-found",
 *   "title": "Not Found",
 *   "status": 404,
 *   "detail": "Document not found: ...",
 *   "timestamp": "..."
 * }
 * </pre>
 *
 * <p>This is a strong interview talking point: RFC 7807 is the industry
 * standard for REST API error bodies (adopted by Spring, NestJS, FastAPI).
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String ERROR_BASE_URI = "https://evalrag.dev/errors/";

    // ── 404 Not Found ─────────────────────────────────────────────────────────

    @ExceptionHandler(DocumentNotFoundException.class)
    public ProblemDetail handleDocumentNotFound(DocumentNotFoundException ex) {
        log.debug("Document not found: {}", ex.getMessage());
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        pd.setType(URI.create(ERROR_BASE_URI + "not-found"));
        pd.setProperty("timestamp", Instant.now());
        return pd;
    }

    // ── 400 Validation errors (from @Valid on request bodies) ─────────────────

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .reduce("", (a, b) -> a.isEmpty() ? b : a + "; " + b);

        log.debug("Validation failed: {}", detail);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        pd.setType(URI.create(ERROR_BASE_URI + "validation-error"));
        pd.setProperty("timestamp", Instant.now());
        return pd;
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ProblemDetail handleConstraintViolation(ConstraintViolationException ex) {
        log.debug("Constraint violation: {}", ex.getMessage());
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        pd.setType(URI.create(ERROR_BASE_URI + "validation-error"));
        pd.setProperty("timestamp", Instant.now());
        return pd;
    }

    // ── 500 Unexpected errors ─────────────────────────────────────────────────

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(ex.getStatusCode()).headers(ex.getHeaders()).body(ex.getBody());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ProblemDetail handleMissingRoute(NoResourceFoundException ex) {
        return ex.getBody();
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail handleStatus(ResponseStatusException ex) {
        return ex.getBody();
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ProblemDetail handleInvalidInput(Exception ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request body or path parameter.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleIntegrityViolation(DataIntegrityViolationException ex) {
        if (ex.getCause() instanceof org.hibernate.exception.ConstraintViolationException violation
                && "uq_documents_content_hash".equals(violation.getConstraintName())) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "The submitted content already belongs to another document.");
        }
        return handleUnexpected(ex);
    }

    @ExceptionHandler(NonTransientAiException.class)
    public ProblemDetail handleModelRejection(NonTransientAiException ex) {
        // Spring AI 1.0 reports the upstream HTTP status in the exception message.
        if (ex.getMessage() != null && ex.getMessage().startsWith("HTTP 429 -")) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                    "The model provider's request quota was exceeded. Retry after the quota resets.");
        }
        log.warn("Model provider rejected a request", ex);
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "The model provider rejected the request.");
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unexpected error", ex);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred. Please try again later.");
        pd.setType(URI.create(ERROR_BASE_URI + "internal-error"));
        pd.setProperty("timestamp", Instant.now());
        return pd;
    }
}
