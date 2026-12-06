package com.louiekury.moderation.report.adapter.in.web;

import com.louiekury.moderation.report.adapter.in.web.security.GatewayAuthentication;
import com.louiekury.moderation.report.application.port.in.ReadPostReports;
import com.louiekury.moderation.report.application.port.in.ReportReceipt;
import com.louiekury.moderation.report.application.port.in.SubmitPostReport;
import com.louiekury.moderation.report.domain.ReportException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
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
@ApiResponses({
        @ApiResponse(responseCode = "401", description = "Gateway가 Bearer 인증을 거부하거나 신고 서비스가 Gateway 신원을 검증할 수 없으면 UNAUTHORIZED.",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                        examples = {
                        @ExampleObject(name = "Gateway", value = "{\"code\":\"UNAUTHORIZED\",\"message\":\"인증이 필요합니다.\"}"),
                        @ExampleObject(name = "신고 서비스", value = "{\"code\":\"UNAUTHORIZED\",\"message\":\"로그인이 필요합니다.\"}")
                        })),
        @ApiResponse(responseCode = "500", description = "신고 서비스의 저장소 처리 실패(INTERNAL_SERVER_ERROR).",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                        examples = {
                        @ExampleObject(name = "저장소 오류", value = "{\"code\":\"INTERNAL_SERVER_ERROR\",\"message\":\"신고 요청을 처리할 수 없습니다.\"}")
                        }))
})
public class ReportController {
    private final SubmitPostReport submissions;
    private final ReadPostReports queries;

    public ReportController(SubmitPostReport submissions, ReadPostReports queries) {
        this.submissions = submissions;
        this.queries = queries;
    }

    @GetMapping("/api/report-reasons")
    @Operation(summary = "게시글의 활성 신고 사유 조회")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "활성 게시글 신고 사유", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "대상 누락(VALIDATION_ERROR) 또는 미지원 대상(INVALID_TARGET_TYPE).",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = {
                            @ExampleObject(name = "대상 누락", value = "{\"code\":\"VALIDATION_ERROR\",\"message\":\"요청 값을 확인해 주세요.\"}"),
                            @ExampleObject(name = "미지원 대상", value = "{\"code\":\"INVALID_TARGET_TYPE\",\"message\":\"게시글 신고 사유만 조회할 수 있습니다.\"}")
                            })),
            @ApiResponse(responseCode = "503", description = "신고 서비스가 인증 또는 DB 연결을 확인할 수 없으면 SERVICE_UNAVAILABLE. Gateway의 검증 의존성 장애 응답에는 본문이 없습니다.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = {
                            @ExampleObject(name = "신고 서비스 인증", value = "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"신고 서비스의 인증을 확인할 수 없습니다.\"}"),
                            @ExampleObject(name = "DB 연결", value = "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"잠시 후 다시 시도해 주세요.\"}")
                            }))
    })
    public Data<List<ReadPostReports.Reason>> reasons(
            @Parameter(schema = @Schema(allowableValues = "POST")) @RequestParam String targetType) {
        if (!"POST".equals(targetType)) {
            throw new ReportWebException(HttpStatus.BAD_REQUEST, "INVALID_TARGET_TYPE", "게시글 신고 사유만 조회할 수 있습니다.");
        }
        return new Data<>(queries.activeReasons());
    }

    @PostMapping("/api/reports")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "게시글 신고 접수", parameters = @Parameter(name = "Idempotency-Key",
            in = ParameterIn.HEADER, required = true, schema = @Schema(type = "string"),
            description = "최초 접수 후 24시간 동안 같은 제출에 재사용하는 키"))
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "최초 접수 또는 최초 접수 후 24시간 미만에 같은 키·입력으로 재전송한 접수증", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "잘못된 본문·키(VALIDATION_ERROR), 사용할 수 없는 사유(INVALID_REPORT_REASON), 자기 신고(SELF_REPORT_NOT_ALLOWED).",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = {
                            @ExampleObject(name = "요청 형식", value = "{\"code\":\"VALIDATION_ERROR\",\"message\":\"신고 요청을 확인해 주세요.\"}"),
                            @ExampleObject(name = "사유 오류", value = "{\"code\":\"INVALID_REPORT_REASON\",\"message\":\"이 게시글에 사용할 수 없는 신고 사유입니다.\"}"),
                            @ExampleObject(name = "자기 신고", value = "{\"code\":\"SELF_REPORT_NOT_ALLOWED\",\"message\":\"본인의 게시글은 신고할 수 없습니다.\"}")
                            })),
            @ApiResponse(responseCode = "404", description = "신규 신고 대상 게시글을 찾을 수 없음(NOT_FOUND).",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = {
                            @ExampleObject(name = "게시글 미존재", value = "{\"code\":\"NOT_FOUND\",\"message\":\"게시글을 찾을 수 없습니다.\"}")
                            })),
            @ApiResponse(responseCode = "409", description = "같은 계정이 같은 글을 다시 신고하면 REPORT_ALREADY_EXISTS. 유효한 기존 키를 다른 입력에 쓰면 IDEMPOTENCY_CONFLICT.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = {
                            @ExampleObject(name = "이미 신고한 글", value = "{\"code\":\"REPORT_ALREADY_EXISTS\",\"message\":\"이미 신고한 게시글입니다.\"}"),
                            @ExampleObject(name = "키 충돌", value = "{\"code\":\"IDEMPOTENCY_CONFLICT\",\"message\":\"같은 요청 키가 다른 신고에 사용됐습니다.\"}")
                            })),
            @ApiResponse(responseCode = "415", description = "요청 본문의 Content-Type 누락 또는 미지원 형식(VALIDATION_ERROR).",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = @ExampleObject(name = "지원하지 않는 형식", value = "{\"code\":\"VALIDATION_ERROR\",\"message\":\""
                                    + ReportErrorHandler.JSON_CONTENT_TYPE_MESSAGE + "\"}"))),
            @ApiResponse(responseCode = "503", description = "신고 서비스의 인증·DB·Board 조회 장애는 SERVICE_UNAVAILABLE. Gateway의 검증 의존성 장애 응답에는 본문이 없습니다.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = {
                            @ExampleObject(name = "신고 서비스 인증", value = "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"신고 서비스의 인증을 확인할 수 없습니다.\"}"),
                            @ExampleObject(name = "DB 연결", value = "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"잠시 후 다시 시도해 주세요.\"}"),
                            @ExampleObject(name = "Board 조회", value = "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"게시글을 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.\"}")
                            }))
    })
    public Data<ReportReceipt> submit(
            @Parameter(hidden = true) @RequestAttribute(GatewayAuthentication.VERIFIED_ACCOUNT) UUID account,
            @RequestBody ReportWrite body, HttpServletRequest request) {
        var keys = Collections.list(request.getHeaders("Idempotency-Key"));
        if (keys.size() != 1) {
            throw new ReportException(ReportException.Failure.VALIDATION_ERROR);
        }
        UUID postId = ReportVoMapper.postId(body);
        return new Data<>(submissions.submit(account, postId, body.reasonCode(), body.content(), keys.get(0)));
    }

    @GetMapping("/api/reports/me")
    @Operation(summary = "본인의 게시글 신고 내역 조회")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "인증된 계정의 게시글 신고 내역", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "잘못된 페이지·크기·상태·대상 필터(VALIDATION_ERROR).",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = {
                            @ExampleObject(name = "조회 조건 오류", value = "{\"code\":\"VALIDATION_ERROR\",\"message\":\"신고 요청을 확인해 주세요.\"}")
                            })),
            @ApiResponse(responseCode = "503", description = "신고 서비스가 인증 또는 DB 연결을 확인할 수 없으면 SERVICE_UNAVAILABLE. Gateway의 검증 의존성 장애 응답에는 본문이 없습니다.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportErrorHandler.ErrorBody.class),
                            examples = {
                            @ExampleObject(name = "신고 서비스 인증", value = "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"신고 서비스의 인증을 확인할 수 없습니다.\"}"),
                            @ExampleObject(name = "DB 연결", value = "{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"잠시 후 다시 시도해 주세요.\"}")
                            }))
    })
    public Data<ReadPostReports.Page> history(
            @Parameter(hidden = true) @RequestAttribute(GatewayAuthentication.VERIFIED_ACCOUNT) UUID account,
            @Parameter(schema = @Schema(type = "integer", minimum = "0", defaultValue = "0"))
            @RequestParam(defaultValue = "0") int page,
            @Parameter(schema = @Schema(type = "integer", minimum = "1", maximum = "50", defaultValue = "10"))
            @RequestParam(defaultValue = "10") int size,
            @Parameter(schema = @Schema(allowableValues = {"RECEIVED", "IN_PROGRESS", "COMPLETED"}))
            @RequestParam(required = false) String status,
            @Parameter(schema = @Schema(allowableValues = "POST")) @RequestParam(required = false) String targetType) {
        return new Data<>(queries.history(account, page, size, status, targetType));
    }

    public record Data<T>(T data) {}
    @Schema(requiredProperties = {"targetType", "targetId", "reasonCode", "content"})
    public record ReportWrite(
            @Schema(allowableValues = "POST")
            @JsonDeserialize(using = JsonStringDeserializer.class) String targetType,
            @Schema(format = "uuid", description = "신고할 게시글의 UUID")
            @JsonDeserialize(using = JsonStringDeserializer.class) String targetId,
            @Schema(description = "활성 신고 사유 조회 API에서 반환한 reasonCode 중 하나")
            @JsonDeserialize(using = JsonStringDeserializer.class) String reasonCode,
            @Schema(minLength = 1, maxLength = 2000, description = "유니코드 코드 포인트 기준 1~2,000자. 공백만 있는 내용은 제출할 수 없습니다.")
            @JsonDeserialize(using = JsonStringDeserializer.class) String content,
            @Schema(type = "null", types = "null", description = "게시글 신고에서는 생략하거나 null을 보냅니다.")
            @JsonDeserialize(using = JsonStringDeserializer.class) String contextPostId) {}
}
