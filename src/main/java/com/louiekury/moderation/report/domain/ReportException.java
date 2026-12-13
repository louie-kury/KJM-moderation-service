package com.louiekury.moderation.report.domain;

public final class ReportException extends RuntimeException {

    public enum Failure {
        VALIDATION_ERROR("신고 요청을 확인해 주세요."),
        INVALID_REPORT_REASON("이 게시글에 사용할 수 없는 신고 사유입니다."),
        SELF_REPORT_NOT_ALLOWED("본인의 게시글은 신고할 수 없습니다."),
        NOT_FOUND("게시글을 찾을 수 없습니다."),
        MEMBER_NOT_FOUND("신고 대상 회원을 찾을 수 없습니다."),
        MEMBER_WITHDRAWN("탈퇴한 회원은 신고할 수 없습니다."),
        REPORT_ALREADY_EXISTS("이미 신고한 게시글입니다."),
        IDEMPOTENCY_CONFLICT("같은 요청 키가 다른 신고에 사용됐습니다."),
        SERVICE_UNAVAILABLE("게시글을 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");

        private final String message;

        Failure(String message) {
            this.message = message;
        }
    }

    private final Failure failure;

    public ReportException(Failure failure) {
        this(failure, failure.message);
    }

    public ReportException(Failure failure, String message) {
        super(message);
        this.failure = failure;
    }

    public String code() {
        return failure.name();
    }
}
