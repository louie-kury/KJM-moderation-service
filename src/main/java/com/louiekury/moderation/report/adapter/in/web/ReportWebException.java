package com.louiekury.moderation.report.adapter.in.web;

import org.springframework.http.HttpStatus;

public final class ReportWebException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public ReportWebException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    HttpStatus status() {
        return status;
    }

    String code() {
        return code;
    }
}
