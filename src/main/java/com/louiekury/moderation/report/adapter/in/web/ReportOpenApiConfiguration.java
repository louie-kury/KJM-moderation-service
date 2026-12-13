package com.louiekury.moderation.report.adapter.in.web;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.function.Consumer;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ReportOpenApiConfiguration {

    @Bean
    OpenApiCustomizer reportResponses() {
        return api -> {
            ModelConverters.getInstance(true).readAll(ReportErrorHandler.ErrorBody.class)
                    .forEach(api.getComponents()::addSchemas);
            var paths = api.getPaths();
            describe(paths.get("/api/report-reasons"), PathItem.HttpMethod.GET, ReportOpenApiConfiguration::reasons);
            describe(paths.get("/api/reports"), PathItem.HttpMethod.POST, ReportOpenApiConfiguration::submission);
            describe(paths.get("/api/reports/me"), PathItem.HttpMethod.GET, ReportOpenApiConfiguration::history);
        };
    }

    private static void describe(PathItem path, PathItem.HttpMethod method, Consumer<ApiResponses> endpoint) {
        if (path == null) {
            return;
        }
        var operation = path.readOperationsMap().get(method);
        if (operation == null) {
            return;
        }
        var responses = operation.getResponses();
        endpoint.accept(responses);
        responses.addApiResponse("401", error("Gateway가 Bearer 인증을 거부하거나 신고 서비스가 Gateway 신원을 검증할 수 없으면 UNAUTHORIZED.",
                example("Gateway", "UNAUTHORIZED", "인증이 필요합니다."),
                example("신고 서비스", "UNAUTHORIZED", "로그인이 필요합니다.")));
        responses.addApiResponse("500", error("신고 서비스의 저장소 처리 실패(INTERNAL_SERVER_ERROR).",
                example("저장소 오류", "INTERNAL_SERVER_ERROR", "신고 요청을 처리할 수 없습니다.")));
    }

    private static void reasons(ApiResponses responses) {
        responses.get("200").setDescription("게시글·댓글·사용자의 활성 신고 사유");
        responses.addApiResponse("400", error("대상 누락(VALIDATION_ERROR) 또는 미지원 대상(INVALID_TARGET_TYPE).",
                example("대상 누락", "VALIDATION_ERROR", "요청 값을 확인해 주세요."),
                example("미지원 대상", "INVALID_TARGET_TYPE", "게시글·댓글·사용자 신고 사유만 조회할 수 있습니다.")));
        responses.addApiResponse("503", unavailable(false));
    }

    private static void submission(ApiResponses responses) {
        responses.get("201").setDescription("최초 접수 또는 최초 접수 후 24시간 미만에 같은 키·입력으로 재전송한 접수증");
        responses.addApiResponse("400", error("잘못된 본문·키 또는 근거 글 작성자 불일치(VALIDATION_ERROR), 사용할 수 없는 사유(INVALID_REPORT_REASON), 자기 신고(SELF_REPORT_NOT_ALLOWED).",
                example("요청 형식", "VALIDATION_ERROR", "신고 요청을 확인해 주세요."),
                example("사유 오류", "INVALID_REPORT_REASON", "이 게시글에 사용할 수 없는 신고 사유입니다."),
                example("자기 신고", "SELF_REPORT_NOT_ALLOWED", "본인의 게시글은 신고할 수 없습니다.")));
        responses.addApiResponse("404", error("게시글·댓글 없음(NOT_FOUND), 회원 없음(MEMBER_NOT_FOUND), 탈퇴 회원(MEMBER_WITHDRAWN).",
                example("게시글 미존재", "NOT_FOUND", "게시글을 찾을 수 없습니다."),
                example("회원 미존재", "MEMBER_NOT_FOUND", "신고 대상 회원을 찾을 수 없습니다."),
                example("탈퇴 회원", "MEMBER_WITHDRAWN", "탈퇴한 회원은 신고할 수 없습니다.")));
        responses.addApiResponse("409", error("같은 계정의 같은 게시글·댓글 신고 또는 같은 회원·근거 게시글 조합은 REPORT_ALREADY_EXISTS. 유효한 기존 키를 다른 입력에 쓰면 IDEMPOTENCY_CONFLICT.",
                example("이미 신고한 글", "REPORT_ALREADY_EXISTS", "이미 신고한 게시글입니다."),
                example("키 충돌", "IDEMPOTENCY_CONFLICT", "같은 요청 키가 다른 신고에 사용됐습니다.")));
        responses.addApiResponse("415", error("요청 본문의 Content-Type 누락 또는 미지원 형식(VALIDATION_ERROR).",
                example("지원하지 않는 형식", "VALIDATION_ERROR", ReportErrorHandler.JSON_CONTENT_TYPE_MESSAGE)));
        responses.addApiResponse("503", unavailable(true));
    }

    private static void history(ApiResponses responses) {
        responses.get("200").setDescription("인증된 계정의 게시글·댓글·사용자 신고 내역");
        responses.addApiResponse("400", error("잘못된 페이지·크기·상태·대상 필터(VALIDATION_ERROR).",
                example("조회 조건 오류", "VALIDATION_ERROR", "신고 요청을 확인해 주세요.")));
        responses.addApiResponse("503", unavailable(false));
    }

    private static ApiResponse unavailable(boolean checksBoard) {
        var identity = example("신고 서비스 인증", "SERVICE_UNAVAILABLE", "신고 서비스의 인증을 확인할 수 없습니다.");
        var database = example("DB 연결", "SERVICE_UNAVAILABLE", "잠시 후 다시 시도해 주세요.");
        if (checksBoard) {
            return error("신고 서비스의 인증·DB·Board·Comment·회원 조회 장애는 SERVICE_UNAVAILABLE. Gateway의 검증 의존성 장애 응답에는 본문이 없습니다.",
                    identity, database, example("Board 조회", "SERVICE_UNAVAILABLE", "게시글을 확인할 수 없습니다. 잠시 후 다시 시도해 주세요."));
        }
        return error("신고 서비스가 인증 또는 DB 연결을 확인할 수 없으면 SERVICE_UNAVAILABLE. Gateway의 검증 의존성 장애 응답에는 본문이 없습니다.",
                identity, database);
    }

    private static ApiResponse error(String description, Example... examples) {
        var json = new MediaType().schema(new Schema<>().$ref("#/components/schemas/ReportError"));
        for (var example : examples) {
            json.addExamples(example.getDescription(), example);
        }
        return new ApiResponse().description(description).content(new Content().addMediaType(APPLICATION_JSON_VALUE, json));
    }

    private static Example example(String name, String code, String message) {
        return new Example().description(name).value(new ReportErrorHandler.ErrorBody(code, message));
    }
}
