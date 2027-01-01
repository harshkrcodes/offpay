package com.offpay.exception;

import org.springframework.http.HttpStatus;

public class AuditArchiveException extends OffPayException {

    public AuditArchiveException(String message, Throwable cause) {
        super(HttpStatus.BAD_GATEWAY, "AUDIT_ARCHIVE_FAILED", message, cause);
    }
}
