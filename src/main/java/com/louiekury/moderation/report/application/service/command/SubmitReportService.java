package com.louiekury.moderation.report.application.service.command;

import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import com.louiekury.moderation.report.application.port.in.SubmitPostReport;
import com.louiekury.moderation.report.application.port.out.PostAuthorLookup;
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
    private final PostReportStore reports;
    private final TransactionTemplate transactions;

    public SubmitReportService(PostAuthorLookup posts, PostReportStore reports, TransactionTemplate transactions) {
        this.posts = posts;
        this.reports = reports;
        this.transactions = transactions;
    }

    @Override
    public ReportReceipt submit(UUID reporter, UUID postId, String reasonCode, String content, String key) {
        if (reporter == null || postId == null || !isValidText(key) || !isValidContent(content)) {
            throw new ReportException(Failure.VALIDATION_ERROR);
        }
        if (!isValidText(reasonCode)) {
            throw new ReportException(Failure.INVALID_REPORT_REASON);
        }
        var submission = new Submission(reporter, postId, reasonCode, content, key);
        var receipt = reports.replay(submission);
        if (receipt.isPresent()) {
            return receipt.get();
        }
        try {
            if (reports.alreadyReported(reporter, postId)) {
                throw new ReportException(Failure.REPORT_ALREADY_EXISTS);
            }
            verifyAuthor(reporter, postId);
            return transactions.execute(transaction -> reports.insert(submission));
        } catch (ReportException failure) {
            // Another request with this key may have committed while we were consulting Board.
            return reports.replay(submission).orElseThrow(() -> failure);
        }
    }

    private void verifyAuthor(UUID reporter, UUID postId) {
        Optional<UUID> author;
        try {
            author = posts.findAuthor(postId);
        } catch (IllegalStateException unavailable) {
            throw new ReportException(Failure.SERVICE_UNAVAILABLE);
        }
        if (author.isEmpty()) {
            throw new ReportException(Failure.NOT_FOUND);
        }
        if (reporter.equals(author.get())) {
            throw new ReportException(Failure.SELF_REPORT_NOT_ALLOWED);
        }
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
