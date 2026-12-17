package com.agenttrust.shared;

import java.util.concurrent.CancellationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (status.value() == 422) {
            log.error("security_audit code=MALFORMED_EVIDENCE status=422");
            var problem = ProblemDetail.forStatusAndDetail(status, "证据格式异常，无法进行可信重建");
            problem.setProperty("code", "MALFORMED_EVIDENCE");
            body = problem;
        }
        return super.handleExceptionInternal(ex, body, headers, status, request);
    }

    @ExceptionHandler(CancellationException.class)
    public ProblemDetail cancelled() {
        log.warn("security_audit code=REQUEST_INTERRUPTED status=503");
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "调用中断，未完成本次操作");
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpectedFailure(Exception failure) {
        log.error(
                "security_audit code=REQUEST_FAILED type={}", failure.getClass().getSimpleName());
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "The request could not be completed.");
    }
}
