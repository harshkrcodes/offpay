package com.offpay.exception;

import com.offpay.exception.ApiErrorResponse.FieldViolation;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PessimisticLockException;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Maps every failure to {@link ApiErrorResponse}. Spring MVC's own exceptions flow through
 * {@link ResponseEntityExceptionHandler} and are rendered with the same envelope.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    /** Constraint names declared in V1__init_offpay_schema.sql that carry business meaning. */
    private static final String UQ_DEVICE_NONCE = "uq_idem_device_nonce";
    private static final String PK_IDEMPOTENCY = "pk_idempotency_records";
    private static final String UQ_JOURNAL_IDEMPOTENCY = "uq_journal_idempotency_key";
    private static final String UQ_ACCOUNT_HANDLE = "uq_accounts_handle";
    private static final List<String> KNOWN_CONSTRAINTS =
            List.of(UQ_DEVICE_NONCE, PK_IDEMPOTENCY, UQ_JOURNAL_IDEMPOTENCY, UQ_ACCOUNT_HANDLE);

    // ------------------------------------------------------------------ Spring MVC overrides

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(fe -> violations.add(new FieldViolation(fe.getField(), fe.getDefaultMessage())));
        ex.getBindingResult().getGlobalErrors()
                .forEach(ge -> violations.add(new FieldViolation(ge.getObjectName(), ge.getDefaultMessage())));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiErrorResponse.of(
                400, "VALIDATION_FAILED", "Request validation failed", path(request), violations));
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
                                                                            HttpHeaders headers,
                                                                            HttpStatusCode status,
                                                                            WebRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            String name = result.getMethodParameter().getParameterName();
            result.getResolvableErrors().forEach(
                    err -> violations.add(new FieldViolation(name, err.getDefaultMessage())));
        });
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiErrorResponse.of(
                400, "VALIDATION_FAILED", "Request validation failed", path(request), violations));
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiErrorResponse.of(
                400, "MALFORMED_REQUEST", "Request body is missing or malformed", path(request)));
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
                                                             HttpStatusCode statusCode, WebRequest request) {
        HttpStatus resolved = HttpStatus.resolve(statusCode.value());
        String code = resolved != null ? resolved.name() : "HTTP_" + statusCode.value();
        String message = resolved != null ? resolved.getReasonPhrase() : "Request failed";
        if (statusCode.is5xxServerError()) {
            log.error("Server error on {}", path(request), ex);
        }
        return ResponseEntity.status(statusCode).headers(headers).body(
                ApiErrorResponse.of(statusCode.value(), code, message, path(request)));
    }

    // ------------------------------------------------------------------ domain

    @ExceptionHandler(OffPayException.class)
    public ResponseEntity<ApiErrorResponse> handleDomain(OffPayException ex, HttpServletRequest request) {
        if (ex.getStatus().is5xxServerError()) {
            log.error("Domain failure {} on {}", ex.getErrorCode(), request.getRequestURI(), ex);
        } else {
            log.info("Domain rejection {} on {}: {}", ex.getErrorCode(), request.getRequestURI(), ex.getMessage());
        }
        return ResponseEntity.status(ex.getStatus()).body(ApiErrorResponse.of(
                ex.getStatus().value(), ex.getErrorCode(), ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgument(IllegalArgumentException ex,
                                                                  HttpServletRequest request) {
        return ResponseEntity.badRequest().body(ApiErrorResponse.of(
                400, "INVALID_ARGUMENT", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(jakarta.validation.ConstraintViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleConstraintViolation(
            jakarta.validation.ConstraintViolationException ex, HttpServletRequest request) {
        List<FieldViolation> violations = ex.getConstraintViolations().stream()
                .map(v -> new FieldViolation(v.getPropertyPath().toString(), v.getMessage()))
                .toList();
        return ResponseEntity.badRequest().body(ApiErrorResponse.of(
                400, "VALIDATION_FAILED", "Request validation failed", request.getRequestURI(), violations));
    }

    // ------------------------------------------------------------------ concurrency

    /** Optimistic lock lost (e.g. concurrent @Version bump on Account): safe to retry. */
    @ExceptionHandler({OptimisticLockingFailureException.class, OptimisticLockException.class})
    public ResponseEntity<ApiErrorResponse> handleOptimisticLock(Exception ex, HttpServletRequest request) {
        log.warn("Optimistic lock conflict on {}: {}", request.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiErrorResponse.of(
                409, "CONCURRENT_MODIFICATION",
                "The resource was modified concurrently; retry the request", request.getRequestURI()));
    }

    /** Pessimistic lock wait timed out, deadlock victim, or serialization failure: transient. */
    @ExceptionHandler({PessimisticLockingFailureException.class, PessimisticLockException.class,
            LockTimeoutException.class})
    public ResponseEntity<ApiErrorResponse> handlePessimisticLock(Exception ex, HttpServletRequest request) {
        log.warn("Lock acquisition failed on {}: {}", request.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(ApiErrorResponse.of(503, "LOCK_TIMEOUT",
                        "The resource is busy; retry shortly", request.getRequestURI()));
    }

    // ------------------------------------------------------------------ persistence

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrity(DataIntegrityViolationException ex,
                                                                HttpServletRequest request) {
        String constraint = findConstraintName(ex);
        String sqlState = findSqlState(ex);
        String path = request.getRequestURI();
        log.warn("Data integrity violation on {} (constraint={}, sqlState={})", path, constraint, sqlState);

        if (UQ_DEVICE_NONCE.equals(constraint)) {
            return conflict(409, "DUPLICATE_NONCE", "This device nonce has already been used", path);
        }
        if (PK_IDEMPOTENCY.equals(constraint) || UQ_JOURNAL_IDEMPOTENCY.equals(constraint)) {
            return conflict(409, "DUPLICATE_IDEMPOTENCY_KEY", "This idempotency key has already been used", path);
        }
        if (UQ_ACCOUNT_HANDLE.equals(constraint)) {
            return conflict(409, "DUPLICATE_HANDLE", "This account handle is already taken", path);
        }
        if ("23505".equals(sqlState)) {
            return conflict(409, "DUPLICATE_RESOURCE", "The resource already exists", path);
        }
        if ("23514".equals(sqlState)) {
            return conflict(422, "CONSTRAINT_VIOLATION", "The operation violates a business constraint", path);
        }
        if ("23503".equals(sqlState)) {
            return conflict(422, "REFERENCE_VIOLATION", "The operation references a missing resource", path);
        }
        return conflict(409, "DATA_INTEGRITY_VIOLATION", "The operation conflicts with existing data", path);
    }

    /** A duplicate raced a still-running settlement: tell the client to retry the same envelope. */
    @ExceptionHandler(SettlementInProgressException.class)
    public ResponseEntity<ApiErrorResponse> handleSettlementInProgress(SettlementInProgressException ex,
                                                                       HttpServletRequest request) {
        return ResponseEntity.status(ex.getStatus())
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(ApiErrorResponse.of(ex.getStatus().value(), ex.getErrorCode(), ex.getMessage(),
                        request.getRequestURI()));
    }

    // ------------------------------------------------------------------ cryptography

    /**
     * 400 for malformed keys/envelopes and failed decryption, 401 for signature failures
     * ({@link InvalidSignatureException}). The underlying JCA cause is logged at debug only.
     */
    @ExceptionHandler(CryptoException.class)
    public ResponseEntity<ApiErrorResponse> handleCrypto(CryptoException ex, HttpServletRequest request) {
        log.warn("Cryptographic rejection {} on {}: {}", ex.getErrorCode(), request.getRequestURI(),
                ex.getMessage());
        log.debug("Cryptographic rejection detail", ex);
        return ResponseEntity.status(ex.getStatus()).body(ApiErrorResponse.of(
                ex.getStatus().value(), ex.getErrorCode(), ex.getMessage(), request.getRequestURI()));
    }

    // ------------------------------------------------------------------ security

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return conflict(403, "ACCESS_DENIED", "You do not have permission to perform this action",
                request.getRequestURI());
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> handleAuthentication(AuthenticationException ex,
                                                                 HttpServletRequest request) {
        return conflict(401, "UNAUTHENTICATED", "Authentication is required", request.getRequestURI());
    }

    // ------------------------------------------------------------------ fallback

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on {}", request.getRequestURI(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ApiErrorResponse.of(
                500, "INTERNAL_ERROR", "An unexpected error occurred", request.getRequestURI()));
    }

    // ------------------------------------------------------------------ helpers

    private static ResponseEntity<ApiErrorResponse> conflict(int status, String code, String message, String path) {
        return ResponseEntity.status(status).body(ApiErrorResponse.of(status, code, message, path));
    }

    private static String path(WebRequest request) {
        return request instanceof ServletWebRequest servletRequest
                ? servletRequest.getRequest().getRequestURI()
                : null;
    }

    private static String findConstraintName(Throwable ex) {
        Set<Throwable> seen = new HashSet<>();
        for (Throwable t = ex; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && cve.getConstraintName() != null) {
                return cve.getConstraintName().toLowerCase();
            }
        }
        seen.clear();
        for (Throwable t = ex; t != null && seen.add(t); t = t.getCause()) {
            String message = t.getMessage();
            if (message == null) {
                continue;
            }
            String lower = message.toLowerCase();
            for (String known : KNOWN_CONSTRAINTS) {
                if (lower.contains(known)) {
                    return known;
                }
            }
        }
        return null;
    }

    private static String findSqlState(Throwable ex) {
        Set<Throwable> seen = new HashSet<>();
        for (Throwable t = ex; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
