package com.louiekury.moderation.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.louiekury.moderation.ModerationApplication;
import com.louiekury.moderation.ModerationTestSchema;
import com.louiekury.moderation.report.application.port.out.PostAuthorLookup;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "MODERATION_TEST_MYSQL_PORT", matches = "[0-9]+")
class ReportHttpIntegrationTest {

    private static final String FIXTURE_KEY = "0123456789abcdef0123456789abcdef";
    private static final String JSON_CONTENT_TYPE_MESSAGE = "신고 요청은 Content-Type: application/json으로 보내 주세요.";
    private static final String REASONS = "/api/report-reasons?targetType=POST";
    private static final String REPORTS = "/api/reports";
    private static final String ME = "/api/reports/me";
    private static final UUID AUTHOR = UUID.randomUUID();
    private final String fixtureId = UUID.randomUUID().toString().replace("-", "");
    private final String schema = "moderationtest" + fixtureId;
    private final String appUser = "moderation_" + fixtureId.substring(0, 16);
    private final HttpClient http = HttpClient.newHttpClient();
    private JdbcTemplate server;
    private JdbcTemplate fixtureDb;
    private JdbcTemplate db;
    private ConfigurableApplicationContext context;
    private URI base;

    @BeforeAll
    void startApp() throws SQLException {
        String url = "jdbc:mysql://127.0.0.1:" + Integer.parseInt(System.getenv("MODERATION_TEST_MYSQL_PORT")) + "/";
        String password = System.getenv("MODERATION_TEST_MYSQL_PASSWORD");
        var fixtureServer = new JdbcTemplate(new DriverManagerDataSource(url, "root", password));
        fixtureServer.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        server = fixtureServer;
        var fixtureDataSource = new DriverManagerDataSource(url + schema, "root", password);
        ModerationTestSchema.initialize(fixtureDataSource);
        fixtureDb = new JdbcTemplate(fixtureDataSource);
        String appPassword = UUID.randomUUID().toString();
        server.execute("CREATE USER '%s'@'%%' IDENTIFIED BY '%s'".formatted(appUser, appPassword));
        server.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON %s.* TO '%s'@'%%'".formatted(schema, appUser));
        context = new SpringApplicationBuilder(ModerationApplication.class, Fixtures.class)
            .run("--server.address=127.0.0.1", "--server.port=0", "--eureka.client.enabled=false",
                "--spring.datasource.url=" + url + schema, "--spring.datasource.username=" + appUser,
                "--spring.datasource.password=" + appPassword,
                "--moderation.board.base-url=http://127.0.0.1:1",
                "--moderation.gateway.internal-token-secret=" + FIXTURE_KEY);
        db = context.getBean(JdbcTemplate.class);
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        base = URI.create("http://127.0.0.1:" + port);
    }

    @AfterAll
    void stopApp() {
        if (context != null) {
            context.close();
        }
        if (server != null) {
            server.execute("DROP DATABASE " + schema);
            server.execute("DROP USER IF EXISTS '%s'@'%%'".formatted(appUser));
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        @Primary
        PostAuthorLookup publicBoard() {
            return post -> Optional.of(AUTHOR);
        }
    }

    @Test
    @DisplayName("준비된 DB에서 DML 계정으로 기동하면 상태가 UP이고 Flyway 이력이 없다")
    void startsOnThePreparedSchemaWithDataPermissionsOnly() throws Exception {
        var request = HttpRequest.newBuilder(base.resolve("/actuator/health")).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertEquals("UP", JsonPath.parse(response.body()).read("$.status", String.class));
        assertEquals(appUser + "@%", db.queryForObject("SELECT CURRENT_USER()", String.class));
        assertEquals(0, db.queryForObject("""
            SELECT COUNT(*) FROM information_schema.TABLES
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'flyway_schema_history'
            """, Integer.class));
    }

    @Test
    void publishesOnlyPublicBearerInputsForEachReportOperation() throws Exception {
        var docs = openApiDocument();
        var schemes = docs.at("/components/securitySchemes");
        var jwtSchemes = new HashSet<String>();
        schemes.properties().forEach(entry -> {
            var scheme = resolve(docs, entry.getValue());
            if ("http".equals(scheme.path("type").asString(""))
                && "bearer".equalsIgnoreCase(scheme.path("scheme").asString(""))
                && "JWT".equalsIgnoreCase(scheme.path("bearerFormat").asString(""))) {
                jwtSchemes.add(entry.getKey());
            }
        });
        assertFalse(jwtSchemes.isEmpty(), "A public HTTP bearer JWT scheme is required");
        for (String path : List.of("/api/report-reasons", REPORTS, ME)) {
            boolean post = path.equals(REPORTS);
            var item = docs.path("paths").path(path);
            var op = item.path(post ? "post" : "get");
            assertFalse(docs.path("paths").has("/moderation-service" + path), path);
            assertFalse(item.has("servers") || op.has("servers"), "Use the Gateway document's root server: " + path);
            var requirements = op.has("security") ? op.get("security") : docs.path("security");
            assertFalse(requirements.isEmpty(), path);
            for (var alternative : requirements) {
                assertEquals(1, alternative.size(), path);
                assertTrue(jwtSchemes.contains(alternative.propertyNames().iterator().next()), path);
            }
            var headers = new HashSet<String>();
            for (var params : List.of(item.path("parameters"), op.path("parameters"))) {
                for (var parameter : params) {
                    var resolved = resolve(docs, parameter);
                    if ("header".equals(resolved.path("in").asString(""))) {
                        headers.add(resolved.path("name").asString(""));
                        assertTrue(resolved.path("required").asBoolean(), path);
                        assertEquals("string", resolve(docs, resolved.path("schema")).path("type").asString(""),
                            path + " " + resolved.path("name").asString(""));
                    }
                }
            }
            assertEquals(post ? Set.of("Idempotency-Key") : Set.of(), headers, path);
        }
    }

    @Test
    void publishesStatusCodesAndJsonExamplesMatchingTheReportHttpContract() throws Exception {
        var docs = openApiDocument();
        for (String path : List.of("/api/report-reasons", REPORTS, ME)) {
            boolean post = path.equals(REPORTS);
            var responses = docs.path("paths").path(path).path(post ? "post" : "get").path("responses");
            var success = resolve(docs, responses.path(post ? "201" : "200"));
            var content = success.path("content");
            assertFalse(content.isEmpty(), path);
            for (var mediaType : content) {
                var data = resolve(docs, resolve(docs, mediaType.path("schema")).at("/properties/data"));
                if (path.equals("/api/report-reasons")) {
                    assertEquals("array", data.path("type").asString(""), path);
                    assertTrue(resolve(docs, data.path("items")).path("properties").has("reasonCode"), path);
                } else {
                    assertTrue(data.path("properties").has(post ? "reportId" : "content"), path);
                }
            }
            var errors = new HashMap<>(Map.of(
                "400", Set.of("VALIDATION_ERROR"), "401", Set.of("UNAUTHORIZED"),
                "500", Set.of("INTERNAL_SERVER_ERROR"), "503", Set.of("SERVICE_UNAVAILABLE")));
            if (post) {
                errors.put("400", Set.of("VALIDATION_ERROR", "INVALID_REPORT_REASON", "SELF_REPORT_NOT_ALLOWED"));
                errors.put("404", Set.of("NOT_FOUND"));
                errors.put("409", Set.of("REPORT_ALREADY_EXISTS", "IDEMPOTENCY_CONFLICT"));
                errors.put("415", Set.of("VALIDATION_ERROR"));
            } else if (path.equals("/api/report-reasons")) {
                errors.put("400", Set.of("VALIDATION_ERROR", "INVALID_TARGET_TYPE"));
            }
            for (var entry : errors.entrySet()) {
                String label = path + " " + entry.getKey();
                var response = resolve(docs, responses.path(entry.getKey()));
                String description = response.path("description").asString("");
                if (entry.getKey().equals("401")) {
                    assertTrue(description.contains("Gateway"), label);
                }
                if (entry.getKey().equals("503")) {
                    assertTrue(description.contains("Gateway") && description.contains("본문"), label);
                    if (post) {
                        assertTrue(description.contains("Board"), label);
                    }
                }
                var json = response.at("/content/application~1json");
                var schema = resolve(docs, json.path("schema"));
                var props = schema.path("properties");
                assertEquals(2, props.size(), label);
                assertEquals("string", props.at("/code/type").asString(""), label);
                assertEquals("string", props.at("/message/type").asString(""), label);
                var codes = new HashSet<String>();
                String expectedMessage = entry.getKey().equals("415") ? JSON_CONTENT_TYPE_MESSAGE : null;
                if (json.has("example")) {
                    codes.add(errorExampleCode(json.get("example"), label, expectedMessage));
                }
                for (var example : json.path("examples")) {
                    codes.add(errorExampleCode(resolve(docs, example).path("value"), label, expectedMessage));
                }
                assertEquals(entry.getValue(), codes, label);
            }
        }
    }

    @Test
    void publishesPostOnlySubmissionBodyAndContentLimits() throws Exception {
        var docs = openApiDocument();
        var body = resolve(docs, docs.path("paths").path(REPORTS).at("/post/requestBody"));
        var schema = resolve(docs, body.at("/content/application~1json/schema"));
        assertEquals(Set.of("targetType", "targetId", "reasonCode", "content"), strings(schema.path("required")));
        var fields = schema.path("properties");
        assertEquals(Set.of("POST"), strings(fields.at("/targetType/enum")));
        assertEquals("uuid", fields.at("/targetId/format").asString(""));
        assertEquals(1, fields.at("/content/minLength").asInt(-1));
        assertEquals(2000, fields.at("/content/maxLength").asInt(-1));
        assertTrue(fields.at("/content/description").asString("").contains("공백"));
        var contextType = fields.at("/contextPostId/type");
        assertEquals(Set.of("null"), contextType.isArray() ? strings(contextType) : Set.of(contextType.asString("")));
    }

    @Test
    void publishesOptionalHistoryFiltersAndRequiredReasonTarget() throws Exception {
        var docs = openApiDocument();
        var history = queryParameters(docs, ME);
        assertEquals(Set.of("page", "size", "status", "targetType"), history.keySet());
        assertTrue(history.values().stream().noneMatch(p -> p.path("required").asBoolean(false)));
        var page = history.get("page").path("schema");
        var size = history.get("size").path("schema");
        assertEquals(0, page.path("minimum").asInt(-1));
        assertEquals(0, page.path("default").asInt(-1));
        assertEquals(1, size.path("minimum").asInt(-1));
        assertEquals(50, size.path("maximum").asInt(-1));
        assertEquals(10, size.path("default").asInt(-1));
        assertEquals(Set.of("RECEIVED", "IN_PROGRESS", "COMPLETED"), strings(history.get("status").at("/schema/enum")));
        assertEquals(Set.of("POST"), strings(history.get("targetType").at("/schema/enum")));
        var reasons = queryParameters(docs, "/api/report-reasons");
        assertEquals(Set.of("targetType"), reasons.keySet());
        assertTrue(reasons.get("targetType").path("required").asBoolean(false));
        assertEquals(Set.of("POST"), strings(reasons.get("targetType").at("/schema/enum")));
    }

    private static Map<String, JsonNode> queryParameters(JsonNode docs, String path) {
        var result = new HashMap<String, JsonNode>();
        for (var parameter : docs.path("paths").path(path).at("/get/parameters")) {
            var value = resolve(docs, parameter);
            if ("query".equals(value.path("in").asString(""))) {
                result.put(value.path("name").asString(), value);
            }
        }
        return result;
    }

    private static Set<String> strings(JsonNode values) {
        var result = new HashSet<String>();
        values.forEach(v -> result.add(v.asString()));
        return result;
    }

    private JsonNode openApiDocument() throws Exception {
        var response = call("/api/docs", null, null, null, null);
        assertEquals(200, response.statusCode());
        return JsonMapper.builder().build().readTree(response.body());
    }

    private static JsonNode resolve(JsonNode docs, JsonNode item) {
        return item.has("$ref") ? docs.at(item.get("$ref").asString().substring(1)) : item;
    }

    private static String errorExampleCode(JsonNode value, String label, String expectedMessage) {
        assertEquals(2, value.size(), label);
        assertFalse(value.path("message").asString("").isBlank(), label);
        if (expectedMessage != null) {
            assertEquals(expectedMessage, value.path("message").asString(), label);
        }
        return value.path("code").asString("");
    }

    @Test
    void requiresIdentityToReadActiveReasons() throws Exception {
        var request = HttpRequest.newBuilder(base.resolve("/api/report-reasons?targetType=POST")).GET().build();
        assertEquals(401, http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
    }

    @ParameterizedTest
    @CsvSource({"text/plain,415", ",415", "application/json,400"})
    void distinguishesUnsupportedContentTypeFromInvalidJsonFields(String contentType, int status) throws Exception {
        var account = UUID.randomUUID();
        var request = HttpRequest.newBuilder(base.resolve(REPORTS))
            .header("X-Account-Id", account.toString())
            .header("X-Internal-Token", token(account, "moderation-service"))
            .header("Idempotency-Key", "media-type")
            .POST(HttpRequest.BodyPublishers.ofString("{}"));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertError(response, status, "VALIDATION_ERROR");
        if (status == 415) {
            assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
            Map<String, Object> error = JsonPath.parse(response.body()).read("$");
            assertEquals(Map.of("code", "VALIDATION_ERROR", "message", JSON_CONTENT_TYPE_MESSAGE), error);
            assertTrue(response.headers().allValues("Accept").stream().anyMatch(value -> value.contains("application/json")));
        }
    }

    @Test
    void requiresVerifiedIdentityOnSubmissionAndHistory() throws Exception {
        var account = UUID.randomUUID();
        assertError(call(REPORTS, null, null, "key", body(UUID.randomUUID(), "상세")), 401, "UNAUTHORIZED");
        assertError(call(ME, account, null, null, null), 401, "UNAUTHORIZED");
        assertError(call(ME, account, token(UUID.randomUUID(), "moderation-service"), null, null), 401, "UNAUTHORIZED");
        assertError(call(ME, account, token(account, "board-service"), null, null), 401, "UNAUTHORIZED");
    }

    @Test
    void listsActivePostReasonsAndRejectsAnInactiveReason() throws Exception {
        var account = UUID.randomUUID();
        assertError(get("/api/report-reasons", account), 400, "VALIDATION_ERROR");
        assertError(get("/api/report-reasons?targetType=COMMENT", account), 400, "INVALID_TARGET_TYPE");
        db.update("""
            INSERT INTO report_reason (uuid,target_type,code,name,active)
            VALUES (UUID(),'POST','INACTIVE_FIXTURE','중지',0),
                   (UUID(),'COMMENT','COMMENT_FIXTURE','댓글용',1)
            """);
        DocumentContext reasons = success(get(REASONS, account), 200);
        List<String> codes = reasons.read("$.data[*].reasonCode");
        assertEquals(Set.of("SPAM","ABUSE","OTHER","PERSONAL_INFORMATION","SEXUAL_CONTENT"), Set.copyOf(codes));
        List<Map<String, Object>> list = reasons.read("$.data");
        assertTrue(list.stream().allMatch(item -> item.keySet().equals(Set.of("reasonCode", "name"))));
        String invalid = body(UUID.randomUUID(), "상세").replace("\"SPAM\"", "\"INACTIVE_FIXTURE\"");
        assertError(post(account, "key", invalid), 400, "INVALID_REPORT_REASON");
    }

    @Test
    void returnsOriginalReceiptOrTypedConflictAndReportsOwnHistoryAfterKeyExpiry() throws Exception {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var post = UUID.randomUUID();
        String input = body(post, "접수 내용 A");
        var receipt = success(post(a, "same-key", input), 201);
        String first = receipt.read("$.data.reportId");
        String received = receipt.read("$.data.receivedAt");
        assertNotNull(UUID.fromString(first));
        var replay = success(post(a, "same-key", input), 201);
        assertEquals(first, replay.<String>read("$.data.reportId"));
        assertEquals(received, replay.<String>read("$.data.receivedAt"));
        assertError(post(a, "new-key", input), 409, "REPORT_ALREADY_EXISTS");
        assertError(post(a, "same-key", body(post, "달라진 내용")), 409, "IDEMPOTENCY_CONFLICT");
        String bReport = success(post(b, "same-key", body(post, "접수 내용 B")), 201).read("$.data.reportId");
        UUID otherPost = UUID.randomUUID();
        String second = success(post(a, "second", body(otherPost, "두 번째")), 201).read("$.data.reportId");
        db.update("UPDATE report_submission_key SET expires_at=UTC_TIMESTAMP(6) WHERE reporter_uuid=?", a.toString());
        assertError(post(a, "same-key", input), 409, "REPORT_ALREADY_EXISTS");

        db.update("""
            UPDATE report SET reviewer_admin_uuid=UUID(), resolution_note='운영 전용 메모',
                created_at='2026-01-05 00:00:00' WHERE reporter_uuid=?
            """, a.toString());
        db.update("UPDATE report SET status='IN_PROGRESS' WHERE uuid=?", first);
        var page0 = success(get(ME + "?size=1&page=0", a), 200);
        var page1 = success(get(ME + "?size=1&page=1", a), 200);
        assertEquals(2, page0.<Integer>read("$.data.totalElements"));
        assertEquals(2, page1.<Integer>read("$.data.totalElements"));
        assertEquals(Stream.of(first, second).sorted(Comparator.reverseOrder()).toList(),
            List.of(page0.<String>read("$.data.content[0].reportId"), page1.<String>read("$.data.content[0].reportId")));
        var filtered = success(get(ME + "?status=IN_PROGRESS&targetType=POST", a), 200);
        assertEquals(1, filtered.<Integer>read("$.data.totalElements"));
        Map<String, Object> row = filtered.read("$.data.content[0]");
        assertEquals(Set.of("reportId","targetId","targetType","contextPostId","targetDeleted","content",
            "reasonCode","reasonName","status","receivedAt"), row.keySet());
        assertEquals(first, row.get("reportId"));
        assertEquals(post.toString(), row.get("targetId"));
        assertEquals("SPAM", row.get("reasonCode"));
        assertEquals("접수 내용 A", row.get("content"));
        assertEquals("IN_PROGRESS", row.get("status"));
        assertNull(row.get("contextPostId"));
        assertFalse(Boolean.TRUE.equals(row.get("targetDeleted")));
        var bHistory = success(get(ME, b), 200);
        assertEquals(1, bHistory.<Integer>read("$.data.totalElements"));
        assertEquals(bReport, bHistory.<String>read("$.data.content[0].reportId"));
        assertEquals(0, success(get(ME, UUID.randomUUID()), 200).<Integer>read("$.data.totalElements"));
    }

    @Test
    void comparesEachReportersFilteredPagesWithIndependentSql() throws Exception {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        for (var account : List.of(a, b)) {
            int total = account.equals(a) ? 4 : 5;
            for (int i = 0; i < total; i++) {
                var receipt = success(post(account, "key-" + i, body(UUID.randomUUID(), "신고 " + i)), 201);
                String reportId = receipt.read("$.data.reportId");
                // Include both distinct and tied receipt times in each account's history.
                db.update("""
                    UPDATE report SET status = ?, created_at = TIMESTAMPADD(SECOND, ?, '2026-01-05 00:00:00')
                    WHERE uuid = ?
                    """, i < 2 ? "IN_PROGRESS" : "RECEIVED", i / 2, reportId);
            }
        }
        for (var account : List.of(a, b)) {
            for (String status : List.of("", "IN_PROGRESS", "RECEIVED")) {
                List<String> ordered = db.queryForList("""
                    SELECT uuid FROM report WHERE reporter_uuid = ? AND target_type = 'POST'
                        AND (? = '' OR status = ?) ORDER BY created_at DESC, uuid DESC
                    """, String.class, account.toString(), status, status);
                assertTrue(ordered.size() >= 2, "Each fixture filter must span multiple pages");
                String filter = status.isEmpty() ? "" : "&targetType=POST&status=" + status;
                for (int page = 0; page <= ordered.size(); page++) {
                    var result = success(get(ME + "?size=1&page=" + page + filter, account), 200);
                    assertEquals(ordered.size(), result.<Integer>read("$.data.totalElements"));
                    assertEquals(ordered.subList(page, Math.min(page + 1, ordered.size())),
                        result.<List<String>>read("$.data.content[*].reportId"));
                }
            }
        }
    }

    @Test
    void retainsBothReportersReceivedHistoriesAfterTheirReasonIsDeactivated() throws Exception {
        var postId = UUID.randomUUID();
        var accounts = List.of(UUID.randomUUID(), UUID.randomUUID());
        var before = new HashMap<UUID, Map<String, Object>>();
        for (var account : accounts) {
            var receipt = success(post(account, "same-key", body(postId, "신고 사유 보존 확인", "OTHER")), 201);
            var history = success(get(ME, account), 200);
            assertEquals(1, history.<Integer>read("$.data.totalElements"));
            assertEquals(receipt.<String>read("$.data.reportId"), history.<String>read("$.data.content[0].reportId"));
            assertEquals(receipt.<String>read("$.data.receivedAt"), history.<String>read("$.data.content[0].receivedAt"));
            assertEquals("RECEIVED", history.<String>read("$.data.content[0].status"));
            assertEquals("OTHER", history.<String>read("$.data.content[0].reasonCode"));
            assertEquals("기타", history.<String>read("$.data.content[0].reasonName"));
            before.put(account, history.read("$.data"));
        }
        assertEquals(1, db.update("""
            UPDATE report_reason SET active=0 WHERE target_type='POST' AND code='OTHER' AND active=1
            """));
        try {
            for (var account : accounts) {
                var reasons = success(get(REASONS, account), 200);
                assertFalse(reasons.<List<String>>read("$.data[*].reasonCode").contains("OTHER"));
                var history = success(get(ME, account), 200);
                assertEquals(before.get(account), history.<Map<String, Object>>read("$.data"));
            }
        } finally {
            db.update("UPDATE report_reason SET active=1 WHERE target_type='POST' AND code='OTHER'");
        }
    }

    @Test
    void readsLegacyReportIdAndJoinedInactiveReasonAtTheStoredUtcTime() throws Exception {
        var account = UUID.randomUUID();
        String reportId = "rp000000-0000-4000-8000-000000000001";
        String reasonId = "rr000000-0000-4000-8000-000000000099";
        String targetId = "b0000000-0000-4000-8000-000000000002";
        db.update("""
            INSERT INTO report_reason (uuid, target_type, code, name, active)
            VALUES (?, 'POST', 'LEGACY_SPAM', '스팸', 0)
            """, reasonId);
        db.update("""
            INSERT INTO report (uuid, reporter_uuid, reporter_type, target_uuid, target_type,
                                content, status, created_at)
            VALUES (?, ?, 'CAREGIVER', ?, 'POST', '예전 신고', 'RECEIVED', '2026-11-22 16:00:00')
            """, reportId, account.toString(), targetId);
        db.update("""
            INSERT INTO report_reason_pick (report_id, report_reason_id)
            SELECT r.id, s.id FROM report r JOIN report_reason s ON s.uuid = ? WHERE r.uuid = ?
            """, reasonId, reportId);

        var page = success(get(ME + "?targetType=POST&status=RECEIVED", account), 200);
        assertEquals(1, page.<Integer>read("$.data.totalElements"));
        assertEquals(reportId, page.<String>read("$.data.content[0].reportId"));
        assertEquals(targetId, page.<String>read("$.data.content[0].targetId"));
        assertEquals("LEGACY_SPAM", page.<String>read("$.data.content[0].reasonCode"));
        assertEquals("스팸", page.<String>read("$.data.content[0].reasonName"));
        assertEquals(Instant.parse("2026-11-22T16:00:00Z"),
            Instant.parse(page.<String>read("$.data.content[0].receivedAt")));
    }

    @Test
    void validatesSubmitInputsAndHistoryBounds() throws Exception {
        var a = UUID.randomUUID();
        var postId = UUID.randomUUID();
        String valid = body(postId, "상세");
        assertEquals(400, post(a, null, valid).statusCode());
        assertEquals(400, post(a, "blank", body(postId, "  ")).statusCode());
        assertEquals(400, post(a, "too-long", body(postId, "🐾".repeat(2001))).statusCode());
        assertError(post(AUTHOR, "self", valid), 400, "SELF_REPORT_NOT_ALLOWED");
        assertEquals(0, success(get(ME, a), 200).<Integer>read("$.data.totalElements"));
        assertEquals(201, post(a, "length-boundary", body(postId, "🐾".repeat(2000))).statusCode());
        assertError(get(ME + "?size=51", a), 400, "VALIDATION_ERROR");
        assertError(get(ME + "?page=-1", a), 400, "VALIDATION_ERROR");
        assertError(get(ME + "?status=BOGUS", a), 400, "VALIDATION_ERROR");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0085", " \u00a0\u0085\u2003 "})
    void rejectsBlankContentContainingNextLineWithoutWriting(String blank) throws Exception {
        var account = UUID.randomUUID();
        var postId = UUID.randomUUID();
        String key = "unicode-content";
        var before = storedRowCounts();
        assertError(post(account, key, body(postId, blank)), 400, "VALIDATION_ERROR");
        assertEquals(before, storedRowCounts());
        String content = blank + "신고 내용" + blank;
        success(post(account, key, body(postId, content)), 201);
        assertEquals(content, success(get(ME, account), 200).<String>read("$.data.content[0].content"));
    }

    private Map<String, Object> storedRowCounts() {
        return db.queryForMap("""
            SELECT (SELECT COUNT(*) FROM report) AS reports,
                   (SELECT COUNT(*) FROM report_reason_pick) AS picks,
                   (SELECT COUNT(*) FROM report_submission_key) AS submission_keys
            """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"42", "true"})
    void rejectsNonStringContentWithoutWriting(String jsonScalar) throws Exception {
        var account = UUID.randomUUID();
        String payload = """
            {"targetType":"POST","targetId":"%s","reasonCode":"SPAM","content":%s}
            """.formatted(UUID.randomUUID(), jsonScalar);
        assertError(post(account, "wrong-type", payload), 400, "VALIDATION_ERROR");
        assertEquals(0, success(get(ME, account), 200).<Integer>read("$.data.totalElements"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM report_submission_key WHERE reporter_uuid=?",
            Integer.class, account.toString()));
    }

    @Test
    void returnsOnlyPublicErrorFieldsWhenReasonPersistenceFails() throws Exception {
        var account = UUID.randomUUID();
        fixtureDb.execute("""
            CREATE TRIGGER fixture_http_failure BEFORE INSERT ON report_reason_pick
            FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture_private_db_diagnostic'
            """);
        try {
            var response = post(account, "fixture-private-key", body(UUID.randomUUID(), "fixture-private-content"));
            assertError(response, 500, "INTERNAL_SERVER_ERROR");
            Map<String, Object> error = JsonPath.parse(response.body()).read("$");
            assertEquals(Set.of("code", "message"), error.keySet());
            assertFalse(((String) error.get("message")).isBlank());
            assertFalse(response.body().contains("fixture_private_db_diagnostic"));
            assertFalse(response.body().contains("fixture-private"));
            assertFalse(response.body().contains("report_reason_pick"));
        } finally {
            fixtureDb.execute("DROP TRIGGER fixture_http_failure");
        }
        assertEquals(0, success(get(ME, account), 200).<Integer>read("$.data.totalElements"));
    }

    private HttpResponse<String> get(String route, UUID account) throws Exception {
        return call(route, account, token(account, "moderation-service"), null, null);
    }

    private HttpResponse<String> post(UUID account, String key, String body) throws Exception {
        return call(REPORTS, account, token(account, "moderation-service"), key, body);
    }

    private HttpResponse<String> call(String route, UUID account, String token, String key, String body) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(route));
        if (account != null) {
            request.header("X-Account-Id", account.toString());
        }
        if (token != null) {
            request.header("X-Internal-Token", token);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String body(UUID post, String content) {
        return body(post, content, "SPAM");
    }

    private static String body(UUID post, String content, String reasonCode) {
        return """
            {"targetType":"POST","targetId":"%s","reasonCode":"%s","content":"%s"}
            """.formatted(post, reasonCode, content);
    }

    private static DocumentContext success(HttpResponse<String> response, int status) {
        assertEquals(status, response.statusCode());
        return JsonPath.parse(response.body());
    }

    private static void assertError(HttpResponse<String> response, int status, String code) {
        assertEquals(status, response.statusCode());
        assertEquals(code, JsonPath.parse(response.body()).<String>read("$.code"));
    }

    private static String token(UUID account, String audience) throws Exception {
        long now = Instant.now().getEpochSecond();
        String claims = """
            {"iss":"gateway","aud":["%s"],"sub":"%s","accountId":"%s","jti":"%s","iat":%d,"exp":%d}
            """.formatted(audience, account, account, UUID.randomUUID(), now, now + 60);
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String signed = encoder.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
            + "." + encoder.encodeToString(claims.getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(FIXTURE_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return signed + "." + encoder.encodeToString(mac.doFinal(signed.getBytes(StandardCharsets.US_ASCII)));
    }
}
