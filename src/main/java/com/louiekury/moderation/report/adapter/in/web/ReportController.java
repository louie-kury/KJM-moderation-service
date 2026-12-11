package com.louiekury.moderation.report.adapter.in.web;

import com.louiekury.moderation.report.adapter.in.web.security.GatewayAuthentication;
import com.louiekury.moderation.report.application.port.in.ReadPostReports;
import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import com.louiekury.moderation.report.application.port.in.SubmitPostReport;
import com.louiekury.moderation.report.domain.ReportException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
@SecurityRequirement(name = "bearerAuth")
public class ReportController {
    private final SubmitPostReport submissions;
    private final ReadPostReports queries;

    public ReportController(SubmitPostReport submissions, ReadPostReports queries) {
        this.submissions = submissions;
        this.queries = queries;
    }

    @GetMapping("/api/report-reasons")
    @Operation(summary = "게시글·사용자의 활성 신고 사유 조회")
    public Data<List<ReadPostReports.Reason>> reasons(
            @Parameter(schema = @Schema(allowableValues = {"POST", "MEMBER"})) @RequestParam String targetType) {
        if ("POST".equals(targetType)) {
            return new Data<>(queries.activeReasons());
        }
        if ("MEMBER".equals(targetType)) {
            return new Data<>(queries.activeReasons(targetType));
        }
        throw new ReportWebException(HttpStatus.BAD_REQUEST, "INVALID_TARGET_TYPE", "게시글·사용자 신고 사유만 조회할 수 있습니다.");
    }

    @PostMapping("/api/reports")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "게시글·사용자 신고 접수", parameters = @Parameter(name = "Idempotency-Key",
            in = ParameterIn.HEADER, required = true, schema = @Schema(type = "string"),
            description = "최초 접수 후 24시간 동안 같은 제출에 재사용하는 키"))
    public Data<ReportReceipt> submit(
            @Parameter(hidden = true) @RequestAttribute(GatewayAuthentication.VERIFIED_ACCOUNT) UUID account,
            @RequestBody ReportWrite body, HttpServletRequest request) {
        var keys = Collections.list(request.getHeaders("Idempotency-Key"));
        if (keys.size() != 1) {
            throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        }
        String key = keys.get(0);
        if ("MEMBER".equals(body.targetType())) {
            var target = ReportVoMapper.memberTarget(body);
            return new Data<>(submissions.submitMember(account, target.memberId(), target.postUuid(),
                body.reasonCode(), body.content(), key));
        }
        UUID postId = ReportVoMapper.postId(body);
        return new Data<>(submissions.submit(account, postId, body.reasonCode(), body.content(), key));
    }

    @GetMapping("/api/reports/me")
    @Operation(summary = "본인의 게시글·사용자 신고 내역 조회")
    public Data<ReportHistoryPage> history(
            @Parameter(hidden = true) @RequestAttribute(GatewayAuthentication.VERIFIED_ACCOUNT) UUID account,
            @Parameter(schema = @Schema(type = "integer", minimum = "0", defaultValue = "0"))
            @RequestParam(defaultValue = "0") int page,
            @Parameter(schema = @Schema(type = "integer", minimum = "1", maximum = "50", defaultValue = "10"))
            @RequestParam(defaultValue = "10") int size,
            @Parameter(schema = @Schema(allowableValues = {"RECEIVED", "IN_PROGRESS", "COMPLETED"}))
            @RequestParam(required = false) String status,
            @Parameter(schema = @Schema(allowableValues = {"POST", "MEMBER"}, defaultValue = "POST")) @RequestParam(required = false) String targetType) {
        return new Data<>(ReportVoMapper.history(queries.history(account, page, size, status, targetType)));
    }

    public record Data<T>(T data) {}
    @Schema(requiredProperties = {"targetType", "targetId", "reasonCode", "content"})
    public record ReportWrite(
            @Schema(allowableValues = {"POST", "MEMBER"})
            @JsonDeserialize(using = JsonStringDeserializer.class) String targetType,
            @Schema(format = "uuid", description = "신고 대상 게시글 또는 회원의 UUID")
            @JsonDeserialize(using = JsonStringDeserializer.class) String targetId,
            @Schema(description = "해당 대상 유형의 활성 신고 사유 조회 API에서 반환한 reasonCode 중 하나")
            @JsonDeserialize(using = JsonStringDeserializer.class) String reasonCode,
            @Schema(minLength = 1, maxLength = 2000, description = "유니코드 코드 포인트 기준 1~2,000자. 공백만 있는 내용은 제출할 수 없습니다.")
            @JsonDeserialize(using = JsonStringDeserializer.class) String content,
            @Schema(type = "null", types = "null", description = "기존 필드입니다. 생략하거나 null을 보냅니다.")
            @JsonDeserialize(using = JsonStringDeserializer.class) String contextPostId,
            @Schema(format = "uuid", description = "MEMBER 신고에만 사용하는 근거 게시글 UUID. 근거 게시글이 없거나 POST 신고인 경우 생략합니다.")
            @JsonDeserialize(using = JsonStringDeserializer.class) String postUuid) {}
}
