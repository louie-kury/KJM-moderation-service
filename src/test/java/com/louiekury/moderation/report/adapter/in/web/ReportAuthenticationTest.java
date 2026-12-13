package com.louiekury.moderation.report.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.louiekury.moderation.report.adapter.in.web.security.GatewayAuthentication;
import com.louiekury.moderation.report.application.port.in.ReadPostReports;
import com.louiekury.moderation.report.application.port.in.SubmitPostReport;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ReportAuthenticationTest {
    private static final String REASONS = "/api/report-reasons?targetType=POST";
    private static final String TOKEN_HEADER = "X-Internal-Token";
    private static final String ACCOUNT_HEADER = "X-Account-Id";
    private static final String TEST_KEY = UUID.randomUUID().toString();
    private static final UUID TEST_ACCOUNT = UUID.randomUUID();

    private final Logger securityLog = (Logger) LoggerFactory.getLogger(GatewayAuthentication.class.getPackageName());
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();

    @BeforeEach
    void attachLogCapture() {
        events.start();
        securityLog.addAppender(events);
    }

    @AfterEach
    void detachLogCapture() {
        securityLog.detachAppender(events);
        events.stop();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("headerFailures")
    @DisplayName("사유 조회의 내부 인증 헤더가 누락되거나 중복되면 실패 검사 이름만 기록한다")
    void logsHeaderFailure(String failure, List<String> accounts, List<String> tokens) throws Exception {
        MockHttpServletRequestBuilder request = get(REASONS);
        accounts.forEach(value -> request.header(ACCOUNT_HEADER, value));
        tokens.forEach(value -> request.header(TOKEN_HEADER, value));

        mockMvc(TEST_KEY).perform(request)
            .andExpect(status().isUnauthorized())
            .andExpect(unauthorizedBody());

        assertSingleFailure(failure);
    }

    static Stream<Arguments> headerFailures() {
        return Stream.of(
            Arguments.of("INTERNAL_TOKEN_HEADER_MISSING", List.of(TEST_ACCOUNT.toString()), List.of()),
            Arguments.of("INTERNAL_TOKEN_HEADER_DUPLICATE", List.of(TEST_ACCOUNT.toString()), List.of("first", "second")),
            Arguments.of("ACCOUNT_HEADER_MISSING", List.of(), List.of("token-without-account")),
            Arguments.of("ACCOUNT_HEADER_DUPLICATE", List.of(TEST_ACCOUNT.toString(), TEST_ACCOUNT.toString()),
                List.of("token-with-duplicate-account"))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tokenFailures")
    @DisplayName("사유 조회에서 토큰 검사가 거부되면 기존 401과 검사 이름 한 줄을 남긴다")
    void logsTokenFailure(String failure, String token) throws Exception {
        mockMvc(TEST_KEY).perform(get(REASONS).header(ACCOUNT_HEADER, TEST_ACCOUNT).header(TOKEN_HEADER, token))
            .andExpect(status().isUnauthorized())
            .andExpect(unauthorizedBody());

        assertSingleFailure(failure);
    }

    static Stream<Arguments> tokenFailures() throws Exception {
        long now = Instant.now().getEpochSecond();
        return Stream.of(
            Arguments.of("TOKEN_READ_OR_SIGNATURE_INVALID", "malformed-test-token"),
            Arguments.of("TOKEN_READ_OR_SIGNATURE_INVALID",
                signedToken(UUID.randomUUID().toString(), "gateway", "moderation-service", TEST_ACCOUNT, now, now + 60)),
            Arguments.of("TOKEN_ISSUER_INVALID",
                signedToken(TEST_KEY, "wrong-test-issuer", "moderation-service", TEST_ACCOUNT, now, now + 60)),
            Arguments.of("TOKEN_AUDIENCE_INVALID",
                signedToken(TEST_KEY, "gateway", "wrong-test-audience", TEST_ACCOUNT, now, now + 60)),
            Arguments.of("TOKEN_ACCOUNT_INVALID",
                signedToken(TEST_KEY, "gateway", "moderation-service", UUID.randomUUID(), now, now + 60)),
            Arguments.of("TOKEN_TIME_INVALID",
                signedToken(TEST_KEY, "gateway", "moderation-service", TEST_ACCOUNT, now - 120, now - 60)),
            Arguments.of("TOKEN_ISSUED_AT_INVALID",
                signedToken(TEST_KEY, "gateway", "moderation-service", TEST_ACCOUNT, now + 60, now + 120)),
            Arguments.of("TOKEN_EXPIRY_INVALID",
                signedToken(TEST_KEY, "gateway", "moderation-service", TEST_ACCOUNT, now, now + 360))
        );
    }

    @Test
    @DisplayName("유효한 내부 신원으로 사유를 조회하면 200을 반환하고 진단 로그가 없다")
    void acceptsValidAuthenticationWithoutDiagnostics() throws Exception {
        long now = Instant.now().getEpochSecond();
        String token = signedToken(TEST_KEY, "gateway", "moderation-service", TEST_ACCOUNT, now, now + 60);

        mockMvc(TEST_KEY).perform(get(REASONS).header(ACCOUNT_HEADER, TEST_ACCOUNT).header(TOKEN_HEADER, token))
            .andExpect(status().isOk())
            .andExpect(content().json("""
                {"data":[{"reasonCode":"OTHER","name":"기타"}]}
                """));

        assertEquals(0, events.list.size());
    }

    @Test
    @DisplayName("내부 인증 키가 없으면 기존 503을 반환하고 진단 로그가 없다")
    void retainsUnavailableResponseWithoutDiagnostics() throws Exception {
        mockMvc("").perform(get(REASONS))
            .andExpect(status().isServiceUnavailable())
            .andExpect(content().json("""
                {"code":"SERVICE_UNAVAILABLE","message":"신고 서비스의 인증을 확인할 수 없습니다."}
                """));

        assertEquals(0, events.list.size());
    }

    @Test
    @DisplayName("다른 신고 경로와 사유 HEAD 요청은 기존 인증 거부 후 진단 로그가 없다")
    void keepsDiagnosticsScopedToReasonGet() throws Exception {
        MockMvc mvc = mockMvc(TEST_KEY);
        mvc.perform(get("/api/reports/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(unauthorizedBody());
        mvc.perform(head(REASONS)).andExpect(status().isUnauthorized());

        assertEquals(0, events.list.size());
    }

    private void assertSingleFailure(String failure) {
        assertEquals(1, events.list.size());
        ILoggingEvent event = events.list.get(0);
        assertEquals(failure, event.getFormattedMessage());
        assertNull(event.getThrowableProxy());
    }

    private static ResultMatcher unauthorizedBody() {
        return content().json("""
            {"code":"UNAUTHORIZED","message":"로그인이 필요합니다."}
            """, JsonCompareMode.STRICT);
    }

    private static MockMvc mockMvc(String key) {
        ReadPostReports queries = mock(ReadPostReports.class);
        when(queries.activeReasons("POST")).thenReturn(List.of(new ReadPostReports.Reason("OTHER", "기타")));

        return standaloneSetup(new ReportController(mock(SubmitPostReport.class), queries))
            .setControllerAdvice(new ReportErrorHandler())
            .addInterceptors(new GatewayAuthentication(key))
            .build();
    }

    private static String signedToken(String key, String issuer, String audience, UUID account, long issuedAt, long expiresAt)
            throws Exception {
        String claims = """
            {"iss":"%s","aud":["%s"],"sub":"%s","accountId":"%s","jti":"%s","iat":%d,"exp":%d}
            """.formatted(issuer, audience, account, account, UUID.randomUUID(), issuedAt, expiresAt);
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String signed = encoder.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8))
            + "." + encoder.encodeToString(claims.getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return signed + "." + encoder.encodeToString(mac.doFinal(signed.getBytes(StandardCharsets.US_ASCII)));
    }
}
