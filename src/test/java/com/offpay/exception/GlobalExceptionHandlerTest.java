package com.offpay.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.mock.web.MockHttpServletRequest;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/transactions");

    @Test
    void domainExceptionKeepsItsStatusAndCode() {
        var response = handler.handleDomain(
                new InsufficientFundsException(UUID.randomUUID(), BigDecimal.TEN, BigDecimal.ONE), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody().code()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(response.getBody().path()).isEqualTo("/api/v1/transactions");
    }

    @Test
    void optimisticLockMapsTo409() {
        var response = handler.handleOptimisticLock(
                new ObjectOptimisticLockingFailureException(Object.class, "id"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().code()).isEqualTo("CONCURRENT_MODIFICATION");
    }

    @Test
    void pessimisticLockTimeoutMapsTo503WithRetryAfter() {
        var response = handler.handlePessimisticLock(new CannotAcquireLockException("timeout"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(response.getBody().code()).isEqualTo("LOCK_TIMEOUT");
    }

    @Test
    void duplicateNonceConstraintMapsToDuplicateNonce() {
        var hibernate = new org.hibernate.exception.ConstraintViolationException(
                "duplicate key", new SQLException("dup", "23505"), "uq_idem_device_nonce");
        var response = handler.handleDataIntegrity(new DataIntegrityViolationException("x", hibernate), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().code()).isEqualTo("DUPLICATE_NONCE");
    }

    @Test
    void duplicateIdempotencyKeyMapsToDuplicateIdempotency() {
        var hibernate = new org.hibernate.exception.ConstraintViolationException(
                "duplicate key", new SQLException("dup", "23505"), "uq_journal_idempotency_key");
        var response = handler.handleDataIntegrity(new DataIntegrityViolationException("x", hibernate), request);

        assertThat(response.getBody().code()).isEqualTo("DUPLICATE_IDEMPOTENCY_KEY");
    }

    @Test
    void checkViolationMapsTo422() {
        var cause = new SQLException("check", "23514");
        var response = handler.handleDataIntegrity(new DataIntegrityViolationException("x", cause), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody().code()).isEqualTo("CONSTRAINT_VIOLATION");
    }
}
