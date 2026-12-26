package com.agenttrust.shared;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler({
        org.springframework.dao.DataAccessException.class,
        org.springframework.transaction.TransactionException.class,
        java.io.UncheckedIOException.class
    })
    public org.springframework.http.ResponseEntity<?> unavailable(RuntimeException failure) {
        return org.springframework.http.ResponseEntity.status(503).body(java.util.Map.of("reason", reason(failure)));
    }

    public static String reason(RuntimeException failure) {
        if (failure instanceof com.agenttrust.evidence.HistoryAnchors.Unavailable) return "ANCHOR_UNAVAILABLE";
        if (failure instanceof org.springframework.transaction.TransactionException) return "TRANSACTION_UNAVAILABLE";
        if (failure instanceof org.springframework.dao.QueryTimeoutException) return "QUERY_TIMEOUT_UNAVAILABLE";
        if (failure instanceof org.springframework.dao.DataAccessException) return "DATABASE_UNAVAILABLE";
        return "UNAVAILABLE";
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpectedFailure(Exception failure) {
        log.error(
                "security_audit code=REQUEST_FAILED type={}", failure.getClass().getSimpleName());
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "The request could not be completed.");
    }
}
