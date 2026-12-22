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
        if (status.value() == 409
                && ex instanceof org.springframework.web.server.ResponseStatusException failure
                && failure.getReason() != null) {
            String message = switch (failure.getReason()) {
                case "RULES_CHANGED" -> "规则版本已变化或未记录，请新建任务";
                case "IN_FLIGHT" -> "确认仍在执行中";
                case "REVOKED" -> "授权已撤销";
                default -> null;
            };
            if (message != null) {
                var problem = ProblemDetail.forStatusAndDetail(status, message);
                problem.setProperty("code", failure.getReason());
                body = problem;
            }
        }
        if (status.value() == 422) {
            String code =
                    ex instanceof com.agenttrust.trace.JournalConflict issue ? issue.getReason() : "MALFORMED_EVIDENCE";
            log.error("security_audit code={} status=422", code);
            var problem = ProblemDetail.forStatusAndDetail(status, "证据格式异常，无法进行可信重建");
            problem.setProperty("code", code);
            body = problem;
        }
        return super.handleExceptionInternal(ex, body, headers, status, request);
    }

    @ExceptionHandler(com.agenttrust.evidence.RejectedAttempt.AuditFailure.class)
    public ProblemDetail auditUnavailable() {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "拒绝证据写入失败，调用已阻止");
        problem.setProperty("code", "AUDIT_WRITE_FAILED");
        return problem;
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
