package com.louiekury.moderation.report.adapter.in.web;

import com.louiekury.moderation.report.domain.ReportException;
import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = ReportController.class)
class ReportErrorHandler {
    static final String JSON_CONTENT_TYPE_MESSAGE = "신고 요청은 Content-Type: application/json으로 보내 주세요.";

    @Schema(name = "ReportError", requiredProperties = {"code", "message"})
    record ErrorBody(String code, String message) {}

    @ExceptionHandler(ReportWebException.class)
    ResponseEntity<ErrorBody> webError(ReportWebException failure) {
        return ResponseEntity.status(failure.status()).body(new ErrorBody(failure.code(), failure.getMessage()));
    }

    @ExceptionHandler(ReportException.class)
    ResponseEntity<ErrorBody> reportError(ReportException failure) {
        HttpStatus status = switch (failure.code()) {
            case "VALIDATION_ERROR", "INVALID_REPORT_REASON", "SELF_REPORT_NOT_ALLOWED" -> HttpStatus.BAD_REQUEST;
            case "REPORT_ALREADY_EXISTS", "IDEMPOTENCY_CONFLICT" -> HttpStatus.CONFLICT;
            case "NOT_FOUND", "MEMBER_NOT_FOUND", "MEMBER_WITHDRAWN" -> HttpStatus.NOT_FOUND;
            case "SERVICE_UNAVAILABLE" -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
        return ResponseEntity.status(status).body(new ErrorBody(failure.code(), failure.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> invalidRequest() {
        return ResponseEntity.badRequest().body(new ErrorBody("VALIDATION_ERROR", "요청 값을 확인해 주세요."));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorBody> invalidBody() {
        return reportError(new ReportException(ReportException.Failure.VALIDATION_ERROR));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorBody> unsupportedMediaType(HttpMediaTypeNotSupportedException failure) {
        return ResponseEntity.status(failure.getStatusCode()).headers(failure.getHeaders())
                .body(new ErrorBody("VALIDATION_ERROR", JSON_CONTENT_TYPE_MESSAGE));
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ErrorBody> databaseError(RuntimeException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof CannotGetJdbcConnectionException || cause instanceof SQLTransientConnectionException
                    || (cause instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("08"))) {
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .body(new ErrorBody("SERVICE_UNAVAILABLE", "잠시 후 다시 시도해 주세요."));
            }
        }
        return ResponseEntity.internalServerError()
                .body(new ErrorBody("INTERNAL_SERVER_ERROR", "신고 요청을 처리할 수 없습니다."));
    }
}
