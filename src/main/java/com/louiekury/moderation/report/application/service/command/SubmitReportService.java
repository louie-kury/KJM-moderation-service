package com.louiekury.moderation.report.application.service.command;

import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import com.louiekury.moderation.report.application.port.in.SubmitPostReport;
import com.louiekury.moderation.report.application.port.in.dto.SubmitReportRequestDto;
import com.louiekury.moderation.report.application.port.out.CommentReportTargetLookup;
import com.louiekury.moderation.report.application.port.out.CommentReportTargetLookup.CommentTarget;
import com.louiekury.moderation.report.application.port.out.MemberReportTargetLookup;
import com.louiekury.moderation.report.application.port.out.MemberReportTargetLookup.MemberStatus;
import com.louiekury.moderation.report.application.port.out.PostAuthorLookup;
import com.louiekury.moderation.report.application.port.out.PostReportQuery;
import com.louiekury.moderation.report.application.port.out.PostReportStore;
import com.louiekury.moderation.report.application.port.out.PostReportStore.Submission;
import com.louiekury.moderation.report.domain.ReportException;
import com.louiekury.moderation.report.domain.ReportException.Failure;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SubmitReportService implements SubmitPostReport {
    private final PostAuthorLookup posts;
    private final MemberReportTargetLookup members;
    private final CommentReportTargetLookup comments;
    private final PostReportQuery queries;
    private final PostReportStore reports;
    private final TransactionTemplate transactions;

    public SubmitReportService(PostAuthorLookup posts, MemberReportTargetLookup members,
                               CommentReportTargetLookup comments, PostReportQuery queries,
                               PostReportStore reports, TransactionTemplate transactions) {
        this.posts = posts;
        this.members = members;
        this.comments = comments;
        this.queries = queries;
        this.reports = reports;
        this.transactions = transactions;
    }

    @Override
    public ReportReceipt submit(SubmitReportRequestDto request) {
        return submit(new Submission(request.getReporter(), request.getTargetId(), request.getPostUuid(),
            request.getReasonCode(), request.getContent(), request.getKey(), request.getTargetType().name()));
    }

    private ReportReceipt submit(Submission submission) {
        boolean memberReport = "MEMBER".equals(submission.targetType());
        boolean commentReport = "COMMENT".equals(submission.targetType());
        if (submission.reporter() == null || submission.targetId() == null
                || (commentReport && submission.postUuid() != null)
                || !isValidText(submission.key()) || !isValidContent(submission.content())) {
            throw new ReportException(Failure.VALIDATION_ERROR);
        }
        if (!isValidText(submission.reasonCode())) {
            throw memberReport
                ? new ReportException(Failure.INVALID_REPORT_REASON, "사용할 수 없는 사용자 신고 사유입니다.")
                : commentReport ? invalidCommentReason() : new ReportException(Failure.INVALID_REPORT_REASON);
        }
        Optional<ReportReceipt> receipt = reports.replay(submission);
        if (receipt.isPresent()) {
            return receipt.get();
        }
        try {
            if (memberReport) {
                verifyMemberTarget(submission);
            }
            Submission verifiedSubmission = commentReport ? verifyCommentTarget(submission) : submission;
            if (reports.alreadyReported(verifiedSubmission)) {
                throw memberReport
                    ? new ReportException(Failure.REPORT_ALREADY_EXISTS, "이미 접수한 사용자 신고입니다.")
                    : commentReport
                        ? new ReportException(Failure.REPORT_ALREADY_EXISTS, "이미 신고한 댓글입니다.")
                        : new ReportException(Failure.REPORT_ALREADY_EXISTS);
            }
            if (!memberReport && !commentReport && submission.reporter().equals(findAuthor(submission.targetId()))) {
                throw new ReportException(Failure.SELF_REPORT_NOT_ALLOWED);
            }
            return transactions.execute(transaction -> reports.insert(verifiedSubmission));
        } catch (ReportException failure) {
            // Another request with this key may have committed during target verification.
            return reports.replay(submission).orElseThrow(() -> failure);
        }
    }

    private Submission verifyCommentTarget(Submission submission) {
        if (queries.activeReasons("COMMENT").stream().noneMatch(reason -> reason.reasonCode().equals(submission.reasonCode()))) {
            throw invalidCommentReason();
        }

        Optional<CommentTarget> comment;
        try {
            comment = comments.findComment(submission.targetId());
        } catch (IllegalStateException unavailable) {
            throw new ReportException(Failure.SERVICE_UNAVAILABLE, "댓글을 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");
        }
        CommentTarget commentTarget = comment.orElseThrow(
            () -> new ReportException(Failure.NOT_FOUND, "댓글을 찾을 수 없습니다."));
        if (submission.reporter().equals(commentTarget.getAuthorUuid())) {
            throw new ReportException(Failure.SELF_REPORT_NOT_ALLOWED, "본인의 댓글은 신고할 수 없습니다.");
        }
        findAuthor(commentTarget.getPostUuid());
        return new Submission(submission.reporter(), submission.targetId(), commentTarget.getPostUuid(),
            submission.reasonCode(), submission.content(), submission.key(), submission.targetType());
    }

    private static ReportException invalidCommentReason() {
        return new ReportException(Failure.INVALID_REPORT_REASON, "댓글 신고에 사용할 수 없는 사유입니다.");
    }

    private void verifyMemberTarget(Submission submission) {
        if (submission.reporter().equals(submission.targetId())) {
            throw new ReportException(Failure.SELF_REPORT_NOT_ALLOWED, "본인 계정은 신고할 수 없습니다.");
        }

        // Recheck under the reason lock during insert in case it changes during the HTTP calls.
        if (queries.activeReasons("MEMBER").stream().noneMatch(reason -> reason.reasonCode().equals(submission.reasonCode()))) {
            throw new ReportException(Failure.INVALID_REPORT_REASON, "사용자 신고에 사용할 수 없는 사유입니다.");
        }
        verifyActiveMember(submission.targetId());
        if (submission.postUuid() != null && !submission.targetId().equals(findAuthor(submission.postUuid()))) {
            throw new ReportException(Failure.VALIDATION_ERROR, "근거 게시글의 작성자와 신고 대상 계정이 일치하지 않습니다.");
        }
    }

    private UUID findAuthor(UUID postId) {
        Optional<UUID> author;
        try {
            author = posts.findAuthor(postId);
        } catch (IllegalStateException unavailable) {
            throw new ReportException(Failure.SERVICE_UNAVAILABLE);
        }
        return author.orElseThrow(() -> new ReportException(Failure.NOT_FOUND));
    }

    private void verifyActiveMember(UUID memberId) {
        MemberStatus status;
        try {
            status = members.findMember(memberId);
        } catch (IllegalStateException unavailable) {
            throw memberLookupUnavailable();
        }
        if (status == null) {
            throw memberLookupUnavailable();
        }
        switch (status) {
            case ACTIVE -> { }
            case WITHDRAWN -> throw new ReportException(Failure.MEMBER_WITHDRAWN);
            case SUSPENDED, NOT_FOUND -> throw new ReportException(Failure.MEMBER_NOT_FOUND);
        }
    }

    private static ReportException memberLookupUnavailable() {
        return new ReportException(Failure.SERVICE_UNAVAILABLE, "신고 대상 계정을 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");
    }

    private static boolean isValidContent(String content) {
        // Java의 공백 판별에서 빠지는 NEL(U+0085)은 본문 유효성 검사에서만 공백으로 취급한다.
        return content != null && content.codePointCount(0, content.length()) <= 2000
            && isValidText(content.replace('\u0085', ' '));
    }

    private static boolean isValidText(String value) {
        return value != null && StandardCharsets.UTF_8.newEncoder().canEncode(value)
            && value.codePoints().anyMatch(code -> !Character.isWhitespace(code) && !Character.isSpaceChar(code));
    }
}
