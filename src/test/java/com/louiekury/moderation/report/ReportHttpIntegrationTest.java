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
import com.louiekury.moderation.report.application.port.out.MemberReportTargetLookup.MemberStatus;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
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
    private static final UUID LEGACY_REPORTER = UUID.randomUUID();
    private static final UUID LEGACY_POST = UUID.randomUUID();
    private static final UUID LEGACY_REPORT = UUID.randomUUID();
    private static final Map<UUID, Optional<UUID>> BOARD_AUTHORS = new ConcurrentHashMap<>();
    private static final Map<UUID, MemberStatus> MEMBER_STATUSES = new ConcurrentHashMap<>();
    private static final Set<UUID> UNAVAILABLE_POSTS = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> UNAVAILABLE_MEMBERS = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger BOARD_CALLS = new AtomicInteger();
    private final Map<UUID, Reply> commentReplies = new ConcurrentHashMap<>();
    private final AtomicInteger commentCalls = new AtomicInteger();
    private final AtomicInteger memberCalls = new AtomicInteger();
    private final Map<UUID, String> serviceTokens = new ConcurrentHashMap<>();
    private final Map<UUID, Reply> overrides = new ConcurrentHashMap<>();
    private HttpServer lookupServer;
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
    void startApp() throws Exception {
        startLookupServer();
        String url = "jdbc:mysql://127.0.0.1:" + Integer.parseInt(System.getenv("MODERATION_TEST_MYSQL_PORT")) + "/";
        String password = System.getenv("MODERATION_TEST_MYSQL_PASSWORD");
        var fixtureServer = new JdbcTemplate(new DriverManagerDataSource(url, "root", password));
        fixtureServer.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        server = fixtureServer;
        var fixtureDataSource = new DriverManagerDataSource(url + schema, "root", password);
        ModerationTestSchema.initialize(fixtureDataSource);
        fixtureDb = new JdbcTemplate(fixtureDataSource);
        prepareLegacyUpgradeFixture();
        try (var connection = fixtureDataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new EncodedResource(
                new FileSystemResource("docs/sql/member-report-upgrade.sql"), StandardCharsets.UTF_8));
            ScriptUtils.executeSqlScript(connection, new EncodedResource(
                new FileSystemResource("docs/sql/comment-report-upgrade.sql"), StandardCharsets.UTF_8));
        }
        String appPassword = UUID.randomUUID().toString();
        server.execute("CREATE USER '%s'@'%%' IDENTIFIED BY '%s'".formatted(appUser, appPassword));
        server.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON %s.* TO '%s'@'%%'".formatted(schema, appUser));
        context = new SpringApplicationBuilder(ModerationApplication.class)
            .run("--server.address=127.0.0.1", "--server.port=0", "--eureka.client.enabled=false",
                "--spring.datasource.url=" + url + schema, "--spring.datasource.username=" + appUser,
                "--spring.datasource.password=" + appPassword,
                "--moderation.board.base-url=http://127.0.0.1:" + lookupServer.getAddress().getPort(),
                "--moderation.member.base-url=http://127.0.0.1:" + lookupServer.getAddress().getPort(),
                "--moderation.comment.base-url=http://127.0.0.1:" + lookupServer.getAddress().getPort(),
                "--MODERATION_INTERNAL_TOKEN_SECRET=" + FIXTURE_KEY);
        db = context.getBean(JdbcTemplate.class);
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        base = URI.create("http://127.0.0.1:" + port);
    }

    private void prepareLegacyUpgradeFixture() {
        fixtureDb.execute("""
            ALTER TABLE report DROP CHECK chk_report_comment_context, DROP INDEX uk_report_comment_once,
                DROP COLUMN reported_comment_uuid, DROP INDEX uk_report_member_once, DROP COLUMN member_context_key,
                DROP COLUMN reported_member_uuid, DROP COLUMN context_post_uuid
            """);
        fixtureDb.update("DELETE FROM report_reason WHERE target_type IN ('MEMBER', 'COMMENT')");
        fixtureDb.update("""
            INSERT INTO report_reason (uuid, target_type, code, name, active)
            VALUES (UUID(), 'MEMBER', 'ABUSE', '기존 비활성 사유', 0)
            """);
        fixtureDb.update("""
            INSERT INTO report (uuid, reporter_uuid, target_uuid, target_type, content, status, created_at)
            VALUES (?, ?, ?, 'POST', 'legacy', 'RECEIVED', UTC_TIMESTAMP())
            """, LEGACY_REPORT.toString(), LEGACY_REPORTER.toString(), LEGACY_POST.toString());
        fixtureDb.update("""
            INSERT INTO report_reason_pick (report_id, report_reason_id)
            SELECT r.id, rr.id FROM report r JOIN report_reason rr
            ON rr.target_type = 'POST' AND rr.code = 'SPAM' WHERE r.uuid = ?
            """, LEGACY_REPORT.toString());
        // POST fingerprint before the upgrade: 4-byte UTF-8 lengths followed by the original bytes.
        fixtureDb.update("""
            INSERT INTO report_submission_key (reporter_uuid, key_digest, input_digest, report_id, expires_at)
            SELECT reporter_uuid, UNHEX(SHA2('legacy-upgrade', 256)),
                UNHEX(SHA2(CONCAT(UNHEX('00000024'), ?, UNHEX('00000004'), 'SPAM',
                    UNHEX('00000006'), 'legacy'), 256)),
                id, created_at + INTERVAL 24 HOUR
            FROM report WHERE uuid = ?
            """, LEGACY_POST.toString(), LEGACY_REPORT.toString());
    }

    @AfterAll
    void stopApp() {
        if (lookupServer != null) {
            lookupServer.stop(0);
        }
        if (context != null) {
            context.close();
        }
        if (server != null) {
            server.execute("DROP DATABASE " + schema);
            server.execute("DROP USER IF EXISTS '%s'@'%%'".formatted(appUser));
        }
    }

    private record Reply(int status, String body) { }

    private void startLookupServer() throws Exception {
        lookupServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        lookupServer.createContext("/api/internal/members/", exchange -> {
            try (exchange) {
                memberCalls.incrementAndGet();
                var path = exchange.getRequestURI().toString();
                if (!"GET".equals(exchange.getRequestMethod()) || !path.endsWith("/status")
                        || exchange.getRequestHeaders().containsKey("X-Account-Id")
                        || exchange.getRequestHeaders().containsKey("Authorization")) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                var id = UUID.fromString(path.split("/")[4]);
                var token = exchange.getRequestHeaders().getFirst("X-Internal-Token");
                if (token != null) {
                    serviceTokens.put(id, token);
                }
                var reply = overrides.getOrDefault(id, memberReply(id));
                byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        lookupServer.createContext("/api/posts/", exchange -> {
            try (exchange) {
                BOARD_CALLS.incrementAndGet();
                var post = UUID.fromString(exchange.getRequestURI().getPath().split("/")[3]);
                var author = BOARD_AUTHORS.getOrDefault(post, Optional.of(AUTHOR));
                if (UNAVAILABLE_POSTS.contains(post) || author.isEmpty()) {
                    exchange.sendResponseHeaders(author.isEmpty() ? 404 : 503, -1);
                    return;
                }
                var detail = """
                    {"data":{"postUuid":"%s","author":{"memberUuid":"%s"}}}
                    """.formatted(post, author.get()).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, detail.length);
                exchange.getResponseBody().write(detail);
            }
        });
        lookupServer.createContext("/api/comments/", exchange -> {
            try (exchange) {
                commentCalls.incrementAndGet();
                UUID commentUuid = UUID.fromString(exchange.getRequestURI().getPath().split("/")[3]);
                Reply reply = commentReplies.getOrDefault(commentUuid, new Reply(404, "{}"));
                byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        lookupServer.start();
    }

    private static Reply memberReply(UUID id) {
        if (UNAVAILABLE_MEMBERS.contains(id)) {
            return new Reply(503, "{}");
        }
        var status = MEMBER_STATUSES.get(id);
        return status == null
            ? new Reply(404, "{\"code\":404,\"errorCode\":\"MEMBER_NOT_FOUND\",\"message\":\"missing\"}")
            : new Reply(200, "{\"code\":200,\"data\":{\"status\":\"" + status + "\"}}");
    }

    @Test
    @DisplayName("공유 키만 설정하면 근거 글 없는 신규 신고는 Member 전용 HS256 토큰으로 조회하고 Board를 호출하지 않는다")
    void signsMemberRequestWithScopedShortLivedToken() throws Exception {
        var target = member(MemberStatus.ACTIVE);
        int before = BOARD_CALLS.get();
        long started = Instant.now().getEpochSecond();
        success(post(UUID.randomUUID(), "direct", memberBody(target, null, "SPAM")), 201);
        assertEquals(before, BOARD_CALLS.get());
        var jwt = serviceTokens.get(target);
        assertNotNull(jwt);
        var parts = jwt.split("\\.");
        assertEquals(3, parts.length);
        var decoder = Base64.getUrlDecoder();
        assertEquals("HS256", JsonPath.parse(new String(decoder.decode(parts[0]), StandardCharsets.UTF_8)).<String>read("$.alg"));
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(FIXTURE_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        var signature = mac.doFinal((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(java.security.MessageDigest.isEqual(signature, decoder.decode(parts[2])));
        var claims = JsonPath.parse(new String(decoder.decode(parts[1]), StandardCharsets.UTF_8));
        assertEquals("moderation-service", claims.<String>read("$.iss"));
        assertEquals("moderation-service", claims.<String>read("$.sub"));
        Object audience = claims.read("$.aud");
        assertTrue("member-service".equals(audience) || List.of("member-service").equals(audience));
        assertEquals("member-status:read", claims.<String>read("$.scope"));
        long issued = claims.<Number>read("$.iat").longValue();
        long expires = claims.<Number>read("$.exp").longValue();
        assertTrue(issued >= started && issued <= Instant.now().getEpochSecond());
        assertTrue(expires > issued && expires - issued <= 60);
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
                errors.put("404", Set.of("NOT_FOUND", "MEMBER_NOT_FOUND", "MEMBER_WITHDRAWN"));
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
    void publishesSubmissionTypesAndContentLimits() throws Exception {
        var docs = openApiDocument();
        var body = resolve(docs, docs.path("paths").path(REPORTS).at("/post/requestBody"));
        var schema = resolve(docs, body.at("/content/application~1json/schema"));
        assertEquals(Set.of("targetType", "targetId", "reasonCode", "content"), strings(schema.path("required")));
        var fields = schema.path("properties");
        assertEquals(Set.of("POST", "COMMENT", "MEMBER"), strings(fields.at("/targetType/enum")));
        assertEquals("uuid", fields.at("/postUuid/format").asString(""));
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
        assertEquals(Set.of("POST", "COMMENT", "MEMBER"), strings(history.get("targetType").at("/schema/enum")));
        assertTrue(history.get("targetType").at("/schema/default").isMissingNode());
        var reasons = queryParameters(docs, "/api/report-reasons");
        assertEquals(Set.of("targetType"), reasons.keySet());
        assertTrue(reasons.get("targetType").path("required").asBoolean(false));
        assertEquals(Set.of("POST", "COMMENT", "MEMBER"), strings(reasons.get("targetType").at("/schema/enum")));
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
    void listsOnlyActiveCommonMemberReasons() throws Exception {
        var account = UUID.randomUUID();
        db.update("""
            INSERT INTO report_reason (uuid,target_type,code,name,active)
            VALUES (UUID(),'MEMBER','MEMBER_ACTIVE_FIXTURE','회원 공통',1),
                   (UUID(),'MEMBER','MEMBER_INACTIVE_FIXTURE','회원 중지',0)
            """);
        DocumentContext reasons = success(get("/api/report-reasons?targetType=MEMBER", account), 200);
        List<String> codes = reasons.read("$.data[*].reasonCode");
        assertTrue(codes.contains("MEMBER_ACTIVE_FIXTURE"));
        assertFalse(codes.contains("MEMBER_INACTIVE_FIXTURE"));
        assertFalse(codes.contains("COMMENT_FIXTURE"));
    }

    @Test
    void preservesLegacyPostContextAndOriginalReceipt() throws Exception {
        var account = UUID.randomUUID();
        var target = UUID.randomUUID();
        String normal = body(target, "legacy context compatibility");
        String explicitNull = normal.replace("{", "{\"contextPostId\":null,");
        String withValue = normal.replace("{", "{\"contextPostId\":\"" + UUID.randomUUID() + "\",");
        String reportId = success(post(account, "legacy-key", explicitNull), 201).read("$.data.reportId");
        assertEquals(reportId, success(post(account, "legacy-key", normal), 201).<String>read("$.data.reportId"));
        assertError(post(account, "rejected-key", withValue), 400, "VALIDATION_ERROR");
        DocumentContext history = success(get(ME, account), 200);
        assertEquals(1, history.<Integer>read("$.data.totalElements"));
        Map<String, Object> row = history.read("$.data.content[0]");
        assertTrue(row.containsKey("contextPostId"));
        assertNull(row.get("contextPostId"));
        assertFalse(row.containsKey("postUuid"));
    }

    @Test
    void listsActivePostReasonsAndRejectsAnInactiveReason() throws Exception {
        var account = UUID.randomUUID();
        assertError(get("/api/report-reasons", account), 400, "VALIDATION_ERROR");
        assertError(get("/api/report-reasons?targetType=UNKNOWN", account), 400, "INVALID_TARGET_TYPE");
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
    @DisplayName("요청 VO 제약 위반은 기존 신고 입력 오류와 같은 code와 message를 반환한다")
    void preservesPublicErrorForInvalidReportWrite() throws Exception {
        var account = UUID.randomUUID();
        var invalidTarget = post(account, "invalid-target", """
            {"targetType":"POST","targetId":"not-a-uuid","reasonCode":"SPAM","content":"신고 내용"}
            """);
        var missingTarget = post(account, "missing-target", """
            {"targetType":"POST","reasonCode":"SPAM","content":"신고 내용"}
            """);

        assertError(invalidTarget, 400, "VALIDATION_ERROR");
        assertError(missingTarget, 400, "VALIDATION_ERROR");
        assertEquals(JsonPath.parse(invalidTarget.body()).<Map<String, String>>read("$"),
            JsonPath.parse(missingTarget.body()).<Map<String, String>>read("$"));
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
    @ValueSource(strings = {"null", "{}", "[]"})
    @DisplayName("본문이 null·객체·배열이면 400을 반환하고 신고를 저장하지 않는다")
    void rejectsMissingValueOrStructuredContentWithoutWriting(String jsonValue) throws Exception {
        var account = UUID.randomUUID();
        String payload = """
            {"targetType":"POST","targetId":"%s","reasonCode":"SPAM","content":%s}
            """.formatted(UUID.randomUUID(), jsonValue);
        assertError(post(account, "wrong-type", payload), 400, "VALIDATION_ERROR");
        assertEquals(0, success(get(ME, account), 200).<Integer>read("$.data.totalElements"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM report_submission_key WHERE reporter_uuid=?",
            Integer.class, account.toString()));
    }

    @Test
    @DisplayName("숫자 본문은 문자열로 저장하고 같은 키와 문자열로 재전송하면 기존 접수증을 반환한다")
    void acceptsNumericContentAsTextAndReusesReceiptForEquivalentString() throws Exception {
        UUID reporter = UUID.randomUUID();
        UUID postUuid = UUID.randomUUID();
        String numericContent = """
            {"targetType":"POST","targetId":"%s","reasonCode":"SPAM","content":123}
            """.formatted(postUuid);
        String key = "numeric-content";

        Map<String, Object> receipt = success(post(reporter, key, numericContent), 201).read("$.data");
        assertEquals(receipt, success(post(reporter, key, body(postUuid, "123")), 201).read("$.data"));
        assertEquals("123", db.queryForObject("SELECT content FROM report WHERE reporter_uuid = ?",
            String.class, reporter.toString()));
        DocumentContext history = success(get(ME, reporter), 200);
        assertEquals(1, history.<Integer>read("$.data.totalElements"));
        assertEquals("123", history.read("$.data.content[0].content"));
    }

    @Test
    @DisplayName("본문을 생략하거나 신고 사유를 숫자로 보내면 400을 반환하고 신고를 저장하지 않는다")
    void stillRequiresContentAndStrictStringReasonCode() throws Exception {
        UUID reporter = UUID.randomUUID();
        UUID postUuid = UUID.randomUUID();
        String missingContent = """
            {"targetType":"POST","targetId":"%s","reasonCode":"SPAM"}
            """.formatted(postUuid);
        String numericReason = """
            {"targetType":"POST","targetId":"%s","reasonCode":123,"content":"123"}
            """.formatted(postUuid);

        assertError(post(reporter, "missing-content", missingContent), 400, "VALIDATION_ERROR");
        assertError(post(reporter, "numeric-reason", numericReason), 400, "VALIDATION_ERROR");
        assertNoSubmission(reporter);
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


    @Test
    void preservesLegacyReportAndActiveIdempotencyAfterMemberSchemaUpgrade() throws Exception {
        String body = body(LEGACY_POST, "legacy");
        DocumentContext receipt = success(post(LEGACY_REPORTER, "legacy-upgrade", body), 201);
        assertEquals(LEGACY_REPORT.toString(), receipt.<String>read("$.data.reportId"));
        var history = success(get(ME + "?targetType=POST", LEGACY_REPORTER), 200);
        assertEquals(1, history.<Integer>read("$.data.totalElements"));
        assertEquals(LEGACY_REPORT.toString(), history.<String>read("$.data.content[0].reportId"));
        assertEquals("SPAM", history.<String>read("$.data.content[0].reasonCode"));
        assertEquals("legacy", history.<String>read("$.data.content[0].content"));
        assertEquals(receipt.<String>read("$.data.receivedAt"),
            history.<String>read("$.data.content[0].receivedAt"));
        assertError(post(LEGACY_REPORTER, "new-after-upgrade", body), 409, "REPORT_ALREADY_EXISTS");
        DocumentContext reasons = success(get("/api/report-reasons?targetType=MEMBER", LEGACY_REPORTER), 200);
        List<String> codes = reasons.read("$.data[*].reasonCode");
        assertTrue(codes.contains("SPAM"));
        assertFalse(codes.contains("ABUSE"));
        assertEquals("기존 비활성 사유", db.queryForObject("""
            SELECT name FROM report_reason WHERE target_type = 'MEMBER' AND code = 'ABUSE'
            """, String.class));
    }

    @Test
    void acceptsMembersWithAndWithoutPostAndPreservesHistoryAfterTargetsDisappear() throws Exception {
        var reporter = UUID.randomUUID();
        var otherReporter = UUID.randomUUID();
        var caregiver = member(MemberStatus.ACTIVE);
        var first = postBy(caregiver);
        var second = postBy(caregiver);
        var noPost = memberBody(caregiver, null, "SPAM");
        var withFirst = memberBody(caregiver, first, "SPAM");

        String directId = success(post(reporter, "member-direct", noPost), 201).read("$.data.reportId");
        String firstId = success(post(reporter, "member-first", withFirst), 201).read("$.data.reportId");
        assertEquals(firstId, success(post(reporter, "member-first", withFirst), 201).<String>read("$.data.reportId"));
        assertError(post(reporter, "member-direct-again", noPost), 409, "REPORT_ALREADY_EXISTS");
        assertError(post(reporter, "member-first-again", withFirst), 409, "REPORT_ALREADY_EXISTS");
        assertError(post(reporter, "member-first", memberBody(caregiver, second, "SPAM")), 409, "IDEMPOTENCY_CONFLICT");
        assertError(post(reporter, "member-first", body(first, "상세")), 409, "IDEMPOTENCY_CONFLICT");
        success(post(reporter, "member-second", memberBody(caregiver, second, "SPAM")), 201);
        success(post(reporter, "legacy-post", body(UUID.randomUUID(), "상세")), 201);
        success(post(otherReporter, "member-first", withFirst), 201);

        BOARD_AUTHORS.put(first, Optional.empty());
        MEMBER_STATUSES.put(caregiver, MemberStatus.WITHDRAWN);
        assertEquals(firstId, success(post(reporter, "member-first", withFirst), 201).<String>read("$.data.reportId"));
        assertEquals(directId, success(post(reporter, "member-direct", noPost), 201).<String>read("$.data.reportId"));
        assertEquals(4, success(get(ME, reporter), 200).<Integer>read("$.data.totalElements"));
        assertEquals(4, success(get(ME + "?status=RECEIVED", reporter), 200).<Integer>read("$.data.totalElements"));
        for (String route : List.of(ME + "?targetType=POST", ME + "?targetType=POST&status=RECEIVED")) {
            DocumentContext postHistory = success(get(route, reporter), 200);
            assertEquals(1, postHistory.<Integer>read("$.data.totalElements"), route);
            Map<String, Object> row = postHistory.read("$.data.content[0]");
            assertEquals("POST", row.get("targetType"), route);
            assertTrue(row.containsKey("contextPostId"), route);
            assertFalse(row.containsKey("postUuid"), route);
        }
        assertEquals(1, success(get(ME + "?targetType=MEMBER", otherReporter), 200).<Integer>read("$.data.totalElements"));
        DocumentContext firstPage = success(get(ME + "?targetType=MEMBER&size=1", reporter), 200);
        assertEquals(3, firstPage.<Integer>read("$.data.totalElements"));
        assertEquals(1, firstPage.<List<?>>read("$.data.content").size());

        DocumentContext history = success(get(ME + "?targetType=MEMBER", reporter), 200);
        List<Map<String, Object>> entries = history.read("$.data.content");
        assertTrue(entries.stream().allMatch(row -> "MEMBER".equals(row.get("targetType"))));
        var attached = entries.stream().filter(row -> firstId.equals(row.get("reportId"))).findFirst().orElseThrow();
        var direct = entries.stream().filter(row -> directId.equals(row.get("reportId"))).findFirst().orElseThrow();
        assertEquals(caregiver.toString(), attached.get("targetId"));
        assertEquals(first.toString(), attached.get("postUuid"));
        assertEquals("SPAM", attached.get("reasonCode"));
        assertEquals("RECEIVED", attached.get("status"));
        assertEquals(Boolean.FALSE, attached.get("targetDeleted"));
        assertNull(direct.get("postUuid"));
        assertFalse(attached.containsKey("contextPostId"));
        assertEquals("MEMBER", db.queryForObject("""
            SELECT rr.target_type FROM report_reason rr
            JOIN report_reason_pick rp ON rp.report_reason_id = rr.id
            JOIN report r ON r.id = rp.report_id
            WHERE r.uuid = ?
            """, String.class, firstId));
    }

    @Test
    @DisplayName("응답 본문을 잃어도 탈퇴·글 삭제·서비스 장애 후 같은 접수증을 외부 호출 없이 돌려준다")
    void replaysCommittedReceiptWithoutAnotherLookupAfterResponseLoss() throws Exception {
        var reporter = UUID.randomUUID();
        var target = member(MemberStatus.ACTIVE);
        var postId = postBy(target);
        var payload = memberBody(target, postId, "SPAM");
        var request = HttpRequest.newBuilder(base.resolve(REPORTS))
            .header("X-Account-Id", reporter.toString())
            .header("X-Internal-Token", token(reporter, "moderation-service"))
            .header("Idempotency-Key", "lost")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        assertEquals(201, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
        int memberBefore = memberCalls.get();
        int boardBefore = BOARD_CALLS.get();
        MEMBER_STATUSES.put(target, MemberStatus.WITHDRAWN);
        BOARD_AUTHORS.put(postId, Optional.empty());
        var replay = success(post(reporter, "lost", payload), 201);
        UNAVAILABLE_MEMBERS.add(target);
        BOARD_AUTHORS.remove(postId);
        UNAVAILABLE_POSTS.add(postId);
        var replayAgain = success(post(reporter, "lost", payload), 201);
        assertEquals(replay.jsonString(), replayAgain.jsonString());
        assertError(post(reporter, "lost", memberBody(target, null, "SPAM")), 409, "IDEMPOTENCY_CONFLICT");
        assertEquals(memberBefore, memberCalls.get());
        assertEquals(boardBefore, BOARD_CALLS.get());
        var history = success(get(ME + "?targetType=MEMBER", reporter), 200);
        assertEquals(1, history.<Integer>read("$.data.totalElements"));
        for (String field : List.of("reportId", "receivedAt")) {
            assertEquals(replay.<String>read("$.data." + field), history.<String>read("$.data.content[0]." + field));
        }
        assertEquals(1, db.queryForObject("""
            SELECT COUNT(*) FROM report r
            JOIN report_reason_pick p ON p.report_id = r.id
            JOIN report_reason rr ON p.report_reason_id = rr.id
            JOIN report_submission_key k ON k.report_id = r.id AND k.reporter_uuid = r.reporter_uuid
            WHERE r.uuid = ? AND r.reporter_uuid = ? AND r.target_uuid = ? AND r.context_post_uuid = ?
              AND r.target_type = 'CAREGIVER' AND r.content = '상세' AND r.status = 'RECEIVED'
              AND rr.target_type = 'MEMBER' AND rr.code = 'SPAM' AND k.expires_at > UTC_TIMESTAMP()
            """, Integer.class, replay.<String>read("$.data.reportId"), reporter.toString(), target.toString(),
            postId.toString()));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class));
    }

    @Test
    @DisplayName("조회 장애로 미저장된 요청은 같은 키로 재시도해도 탈퇴를 다시 확인한다")
    void retriesUncommittedMemberLookupAndRejectsWithdrawal() throws Exception {
        var reporter = UUID.randomUUID();
        var target = member(MemberStatus.ACTIVE);
        var payload = memberBody(target, postBy(target), "SPAM");
        int before = memberCalls.get();
        int boardBefore = BOARD_CALLS.get();
        UNAVAILABLE_MEMBERS.add(target);
        assertError(post(reporter, "retry", payload), 503, "SERVICE_UNAVAILABLE");
        UNAVAILABLE_MEMBERS.remove(target);
        MEMBER_STATUSES.put(target, MemberStatus.WITHDRAWN);
        assertError(post(reporter, "retry", payload), 404, "MEMBER_WITHDRAWN");
        assertEquals(before + 2, memberCalls.get());
        assertEquals(boardBefore, BOARD_CALLS.get());
        assertNoSubmission(reporter);
    }

    @Test
    @DisplayName("Member 인증 오류·잘못된 본문은 저장 없이 차단하고 내부 응답을 숨긴다")
    void rejectsUntrustedMemberResponses() throws Exception {
        var reporter = UUID.randomUUID();
        var target = member(MemberStatus.ACTIVE);
        var payload = memberBody(target, null, "SPAM");
        for (var reply : List.of(new Reply(401, "private-token"), new Reply(403, "private-token"),
                new Reply(404, "{\"code\":404,\"errorCode\":\"OTHER\"}"),
                new Reply(200, "{\"code\":200,\"data\":{\"status\":\"OTHER\"}}"),
                new Reply(200, "{\"code\":503,\"data\":{\"status\":\"ACTIVE\"}}"),
                new Reply(200, "malformed"), new Reply(200, "{}"))) {
            overrides.put(target, reply);
            var response = post(reporter, "denied", payload);
            assertError(response, 503, "SERVICE_UNAVAILABLE");
            assertFalse(response.body().contains("private-token"));
        }
        assertNoSubmission(reporter);
    }

    @Test
    @DisplayName("근거 글 및 기존 게시글 조회 장애 시 신고와 멱등 키를 남기지 않는다")
    void rejectsBoardFailureForBothReportTypes() throws Exception {
        var reporter = UUID.randomUUID();
        var target = member(MemberStatus.ACTIVE);
        var postId = postBy(target);
        UNAVAILABLE_POSTS.add(postId);
        assertError(post(reporter, "member", memberBody(target, postId, "SPAM")), 503, "SERVICE_UNAVAILABLE");
        assertError(post(reporter, "post", body(postId, "상세")), 503, "SERVICE_UNAVAILABLE");
        assertNoSubmission(reporter);
    }

    @Test
    @DisplayName("사용자 신고의 사유 저장 실패는 신고·사유·멱등 키를 모두 롤백한다")
    void rollsBackMemberSubmissionWhenReasonPickFails() throws Exception {
        var reporter = UUID.randomUUID();
        int picks = db.queryForObject("SELECT COUNT(*) FROM report_reason_pick", Integer.class);
        fixtureDb.execute("""
            CREATE TRIGGER fixture_member_failure BEFORE INSERT ON report_reason_pick
            FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture_failure'
            """);
        try {
            var payload = memberBody(member(MemberStatus.ACTIVE), null, "SPAM");
            assertError(post(reporter, "rollback", payload), 500, "INTERNAL_SERVER_ERROR");
        } finally {
            fixtureDb.execute("DROP TRIGGER fixture_member_failure");
        }
        assertNoSubmission(reporter);
        assertEquals(picks, db.queryForObject("SELECT COUNT(*) FROM report_reason_pick", Integer.class));
    }

    private void assertNoSubmission(UUID reporter) {
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM report WHERE reporter_uuid = ?",
            Integer.class, reporter.toString()));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM report_submission_key WHERE reporter_uuid = ?",
            Integer.class, reporter.toString()));
    }

    @Test
    void rejectsInvalidMemberReportsWithoutWriting() throws Exception {
        var reporter = member(MemberStatus.ACTIVE);
        var caregiver = member(MemberStatus.ACTIVE);
        var otherMember = member(MemberStatus.ACTIVE);
        var deleted = postBy(caregiver);
        BOARD_AUTHORS.put(deleted, Optional.empty());
        var unavailable = UUID.randomUUID();
        UNAVAILABLE_MEMBERS.add(unavailable);
        db.update("""
            INSERT INTO report_reason (uuid,target_type,code,name,active)
            VALUES (UUID(),'MEMBER','MEMBER_DISABLED_SUBMISSION','회원 중지',0)
            """);

        var validBody = memberBody(caregiver, null, "SPAM");
        int before = memberCalls.get();
        assertError(call(REPORTS, reporter, token(otherMember, "moderation-service"), "forged", validBody),
            401, "UNAUTHORIZED");
        assertError(post(reporter, "invalid-id", validBody.replace(caregiver.toString(), "1-1-1-1-1")),
            400, "VALIDATION_ERROR");
        assertError(post(reporter, "blank", validBody.replace("상세", "  ")), 400, "VALIDATION_ERROR");
        assertError(post(reporter, "long", validBody.replace("상세", "가".repeat(2001))), 400, "VALIDATION_ERROR");
        assertError(post(reporter, "unknown-reason", memberBody(caregiver, null, "UNKNOWN_REASON")),
            400, "INVALID_REPORT_REASON");
        assertEquals(before, memberCalls.get());
        assertError(call(REPORTS, null, null, "no-auth", memberBody(caregiver, null, "SPAM")), 401, "UNAUTHORIZED");
        assertError(post(reporter, "self", memberBody(reporter, null, "SPAM")), 400, "SELF_REPORT_NOT_ALLOWED");
        assertError(post(reporter, "self-post", memberBody(reporter, postBy(reporter), "SPAM")),
            400, "SELF_REPORT_NOT_ALLOWED");
        assertError(post(reporter, "deleted", memberBody(caregiver, deleted, "SPAM")), 404, "NOT_FOUND");
        assertError(post(reporter, "unknown", memberBody(UUID.randomUUID(), null, "SPAM")), 404, "MEMBER_NOT_FOUND");
        assertError(post(reporter, "suspended", memberBody(member(MemberStatus.SUSPENDED), null, "SPAM")), 404, "MEMBER_NOT_FOUND");
        assertError(post(reporter, "withdrawn", memberBody(member(MemberStatus.WITHDRAWN), null, "SPAM")),
            404, "MEMBER_WITHDRAWN");
        assertError(post(reporter, "unavailable", memberBody(unavailable, null, "SPAM")), 503, "SERVICE_UNAVAILABLE");
        assertError(post(reporter, "wrong-author", memberBody(caregiver, postBy(otherMember), "SPAM")),
            400, "VALIDATION_ERROR");
        var validPost = postBy(caregiver);
        assertError(post(reporter, "bad-uuid",
            memberBody(caregiver, validPost, "SPAM").replace(validPost.toString(), "bad-uuid")),
            400, "VALIDATION_ERROR");
        assertError(post(reporter, "old-field",
            memberBody(caregiver, validPost, "SPAM").replace("postUuid", "contextPostId")),
            400, "VALIDATION_ERROR");
        assertError(post(reporter, "inactive-caregiver", memberBody(caregiver, null, "MEMBER_DISABLED_SUBMISSION")),
            400, "INVALID_REPORT_REASON");
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM report WHERE reporter_uuid = ?",
            Integer.class, reporter.toString()));
        success(post(reporter, "post-despite-member-outage", body(UUID.randomUUID(), "상세")), 201);
    }

    private static UUID member(MemberStatus type) {
        var id = UUID.randomUUID();
        MEMBER_STATUSES.put(id, type);
        return id;
    }

    private static UUID postBy(UUID author) {
        var id = UUID.randomUUID();
        BOARD_AUTHORS.put(id, Optional.of(author));
        return id;
    }

    private static String memberBody(UUID target, UUID postUuid, String reasonCode) {
        String optionalPost = postUuid == null ? "" : ",\"postUuid\":\"" + postUuid + "\"";
        return """
            {"targetType":"MEMBER","targetId":"%s","reasonCode":"%s","content":"상세"%s}
            """.formatted(target, reasonCode, optionalPost);
    }

    @Test
    @DisplayName("댓글과 대댓글을 접수하면 원글 맥락과 함께 전체 내역에 표시한다")
    void acceptsCommentAndReplyWithBoardContextAndListsMixedHistory() throws Exception {
        UUID reporter = UUID.randomUUID();
        UUID postUuid = postBy(reporter);
        UUID commentUuid = commentOn(postUuid, AUTHOR, null);
        UUID replyUuid = commentOn(postUuid, AUTHOR, commentUuid);

        String commentReportId = success(post(reporter, "comment", commentBody(commentUuid, "SPAM")), 201)
            .read("$.data.reportId");
        commentReplies.remove(commentUuid);
        String replyReportId = success(post(reporter, "reply", commentBody(replyUuid, "SPAM")), 201)
            .read("$.data.reportId");
        success(post(reporter, "post", body(postBy(AUTHOR), "상세")), 201);
        success(post(reporter, "member", memberBody(member(MemberStatus.ACTIVE), null, "SPAM")), 201);
        commentReplies.remove(replyUuid);
        BOARD_AUTHORS.put(postUuid, Optional.empty());

        int commentCallsBeforeHistory = commentCalls.get();
        int boardCallsBeforeHistory = BOARD_CALLS.get();
        DocumentContext comments = success(get(ME + "?targetType=COMMENT", reporter), 200);
        assertEquals(2, comments.<Integer>read("$.data.totalElements"));
        List<Map<String, Object>> commentEntries = comments.read("$.data.content");
        assertEquals(Set.of(commentReportId, replyReportId),
            Set.copyOf(comments.<List<String>>read("$.data.content[*].reportId")));
        assertTrue(commentEntries.stream().allMatch(row -> postUuid.toString().equals(row.get("postUuid"))));
        assertTrue(commentEntries.stream().allMatch(row -> "COMMENT".equals(row.get("targetType"))));
        assertEquals(2, db.queryForObject("""
            SELECT COUNT(*) FROM report WHERE reporter_uuid = ? AND target_type = 'COMMENT' AND context_post_uuid = ?
            """, Integer.class, reporter.toString(), postUuid.toString()));

        DocumentContext all = success(get(ME, reporter), 200);
        List<String> allReportIds = all.read("$.data.content[*].reportId");
        assertEquals(4, all.<Integer>read("$.data.totalElements"));
        assertEquals(db.queryForList("""
            SELECT uuid FROM report WHERE reporter_uuid = ? ORDER BY created_at DESC, uuid DESC
            """, String.class, reporter.toString()), allReportIds);
        assertEquals(Set.of("POST", "COMMENT", "MEMBER"),
            Set.copyOf(all.<List<String>>read("$.data.content[*].targetType")));
        for (int page = 0; page < allReportIds.size(); page++) {
            DocumentContext pageResult = success(get(ME + "?size=1&status=RECEIVED&page=" + page, reporter), 200);
            assertEquals(4, pageResult.<Integer>read("$.data.totalElements"));
            assertEquals(allReportIds.get(page), pageResult.<String>read("$.data.content[0].reportId"));
        }
        assertEquals(1, success(get(ME + "?targetType=POST", reporter), 200).<Integer>read("$.data.totalElements"));
        assertEquals(1, success(get(ME + "?targetType=MEMBER", reporter), 200).<Integer>read("$.data.totalElements"));
        assertEquals(0, success(get(ME, UUID.randomUUID()), 200).<Integer>read("$.data.totalElements"));
        assertEquals(commentCallsBeforeHistory, commentCalls.get());
        assertEquals(boardCallsBeforeHistory, BOARD_CALLS.get());
    }

    @Test
    @DisplayName("잘못되거나 조회할 수 없는 댓글 신고는 저장하지 않는다")
    void rejectsInvalidSelfMissingAndUnavailableCommentReportsWithoutWriting() throws Exception {
        UUID reporter = UUID.randomUUID();
        UUID postUuid = postBy(AUTHOR);
        UUID ownComment = commentOn(postUuid, reporter, null);
        UUID ownReply = commentOn(postUuid, reporter, ownComment);
        UUID unavailable = UUID.randomUUID();
        UUID malformed = UUID.randomUUID();
        commentReplies.put(unavailable, new Reply(503, "{}"));
        commentReplies.put(malformed, commentReply(UUID.randomUUID(), postUuid, AUTHOR, null));
        UUID deletedPostUuid = postBy(AUTHOR);
        BOARD_AUTHORS.put(deletedPostUuid, Optional.empty());
        UUID unavailablePostUuid = postBy(AUTHOR);
        UNAVAILABLE_POSTS.add(unavailablePostUuid);
        UUID target = commentOn(postUuid, AUTHOR, null);
        db.update("""
            INSERT INTO report_reason (uuid, target_type, code, name, active)
            VALUES (UUID(), 'COMMENT', 'COMMENT_DISABLED_FIXTURE', '댓글 중지', 0)
            """);
        List<String> reasonCodes = success(get("/api/report-reasons?targetType=COMMENT", reporter), 200)
            .read("$.data[*].reasonCode");
        assertTrue(reasonCodes.containsAll(Set.of("ABUSE", "SEXUAL_CONTENT", "SPAM", "PERSONAL_INFORMATION", "OTHER")));
        assertFalse(reasonCodes.contains("COMMENT_DISABLED_FIXTURE"));
        assertError(post(reporter, "inactive", commentBody(target, "COMMENT_DISABLED_FIXTURE")),
            400, "INVALID_REPORT_REASON");
        assertError(post(reporter, "own", commentBody(ownComment, "SPAM")), 400, "SELF_REPORT_NOT_ALLOWED");
        assertError(post(reporter, "own-reply", commentBody(ownReply, "SPAM")), 400, "SELF_REPORT_NOT_ALLOWED");
        assertError(post(reporter, "not-found", commentBody(UUID.randomUUID(), "SPAM")), 404, "NOT_FOUND");
        assertError(post(reporter, "deleted-post", commentBody(commentOn(deletedPostUuid, AUTHOR, null), "SPAM")),
            404, "NOT_FOUND");
        assertError(post(reporter, "board-error", commentBody(commentOn(unavailablePostUuid, AUTHOR, null), "SPAM")),
            503, "SERVICE_UNAVAILABLE");
        assertError(post(reporter, "comment-error", commentBody(unavailable, "SPAM")), 503, "SERVICE_UNAVAILABLE");
        assertError(post(reporter, "wrong-uuid", commentBody(malformed, "SPAM")), 503, "SERVICE_UNAVAILABLE");
        assertError(post(reporter, "client-context", commentBody(target, "SPAM")
            .replace("\n", "").replace("}", ",\"postUuid\":\"" + postUuid + "\"}")),
            400, "VALIDATION_ERROR");
        assertNoSubmission(reporter);
    }

    @Test
    @DisplayName("미접수 댓글은 재검증하고 접수 완료 요청은 외부 조회 없이 재응답한다")
    void revalidatesUncommittedCommentAndReplaysCommittedReceiptWithoutLookups() throws Exception {
        UUID reporter = UUID.randomUUID();
        UUID postUuid = postBy(AUTHOR);
        UUID commentUuid = UUID.randomUUID();
        String payload = commentBody(commentUuid, "SPAM");

        commentReplies.put(commentUuid, new Reply(503, "{}"));
        assertError(post(reporter, "retry-comment", payload), 503, "SERVICE_UNAVAILABLE");
        assertNoSubmission(reporter);
        commentReplies.put(commentUuid, commentReply(commentUuid, postUuid, AUTHOR, null));
        Map<String, Object> receipt = success(post(reporter, "retry-comment", payload), 201).read("$.data");
        assertError(post(reporter, "duplicate-comment", payload), 409, "REPORT_ALREADY_EXISTS");
        commentReplies.remove(commentUuid);
        BOARD_AUTHORS.put(postUuid, Optional.empty());
        int commentCallsBeforeReplay = commentCalls.get();
        int boardCallsBeforeReplay = BOARD_CALLS.get();

        assertEquals(receipt, success(post(reporter, "retry-comment", payload), 201).read("$.data"));
        assertError(post(reporter, "retry-comment", commentBody(commentUuid, "ABUSE")), 409, "IDEMPOTENCY_CONFLICT");
        assertEquals(commentCallsBeforeReplay, commentCalls.get());
        assertEquals(boardCallsBeforeReplay, BOARD_CALLS.get());
        assertEquals(1, success(get(ME + "?targetType=COMMENT", reporter), 200).<Integer>read("$.data.totalElements"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("동시 댓글 신고는 한 건만 저장하고 멱등 키에 따라 접수증 또는 중복 오류를 반환한다")
    void resolvesConcurrentCommentSubmissionsUsingCommittedReceiptOrDuplicate(boolean sameKey) throws Exception {
        UUID reporter = UUID.randomUUID();
        UUID commentUuid = commentOn(postBy(AUTHOR), AUTHOR, null);
        String payload = commentBody(commentUuid, "SPAM");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<HttpResponse<String>> first = executor.submit(
                () -> concurrentRequest(reporter, "comment-race-a", payload, ready, start));
            String secondKey = sameKey ? "comment-race-a" : "comment-race-b";
            Future<HttpResponse<String>> second = executor.submit(
                () -> concurrentRequest(reporter, secondKey, payload, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            HttpResponse<String> firstResult = first.get(20, TimeUnit.SECONDS);
            HttpResponse<String> secondResult = second.get(20, TimeUnit.SECONDS);
            if (sameKey) {
                assertEquals(success(firstResult, 201).<Map<String, Object>>read("$.data"),
                    success(secondResult, 201).<Map<String, Object>>read("$.data"));
            } else {
                assertEquals(List.of(201, 409), Stream.of(firstResult, secondResult)
                    .map(HttpResponse::statusCode).sorted().toList());
                assertError(firstResult.statusCode() == 409 ? firstResult : secondResult,
                    409, "REPORT_ALREADY_EXISTS");
            }
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM report WHERE reporter_uuid = ?",
                Integer.class, reporter.toString()));
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM report_submission_key WHERE reporter_uuid = ?",
                Integer.class, reporter.toString()));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("댓글 신고 사유 저장이 실패하면 신고와 멱등 키를 롤백한다")
    void rollsBackCommentReportAndKeyWhenReasonPersistenceFails() throws Exception {
        UUID reporter = UUID.randomUUID();
        UUID commentUuid = commentOn(postBy(AUTHOR), AUTHOR, null);
        int picks = db.queryForObject("SELECT COUNT(*) FROM report_reason_pick", Integer.class);
        fixtureDb.execute("""
            CREATE TRIGGER fixture_comment_failure BEFORE INSERT ON report_reason_pick
            FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture_failure'
            """);
        try {
            assertError(post(reporter, "comment-rollback", commentBody(commentUuid, "SPAM")),
                500, "INTERNAL_SERVER_ERROR");
        } finally {
            fixtureDb.execute("DROP TRIGGER fixture_comment_failure");
        }
        assertNoSubmission(reporter);
        assertEquals(picks, db.queryForObject("SELECT COUNT(*) FROM report_reason_pick", Integer.class));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class));
    }

    private UUID commentOn(UUID postUuid, UUID authorUuid, UUID parentUuid) {
        UUID commentUuid = UUID.randomUUID();
        commentReplies.put(commentUuid, commentReply(commentUuid, postUuid, authorUuid, parentUuid));
        return commentUuid;
    }

    private static Reply commentReply(UUID commentUuid, UUID postUuid, UUID authorUuid, UUID parentUuid) {
        String parent = parentUuid == null ? "null" : "\"" + parentUuid + "\"";
        return new Reply(200, """
            {"data":{"commentUuid":"%s","postUuid":"%s","authorUuid":"%s","parentCommentUuid":%s,"deleted":false}}
            """.formatted(commentUuid, postUuid, authorUuid, parent));
    }

    private static String commentBody(UUID commentUuid, String reason) {
        return """
            {"targetType":"COMMENT","targetId":"%s","reasonCode":"%s","content":"상세"}
            """.formatted(commentUuid, reason);
    }

    @Test
    void acceptsConcurrentMemberReportsOnlyOnce() throws Exception {
        var account = UUID.randomUUID();
        var target = member(MemberStatus.ACTIVE);
        var body = memberBody(target, null, "SPAM");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> concurrentRequest(account, "member-race-a", body, ready, start));
            var second = executor.submit(() -> concurrentRequest(account, "member-race-b", body, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            var results = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            assertEquals(List.of(201, 409), results.stream().map(HttpResponse::statusCode).sorted().toList());
            assertError(results.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow(),
                409, "REPORT_ALREADY_EXISTS");
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM report WHERE reporter_uuid = ?",
                Integer.class, account.toString()));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private HttpResponse<String> concurrentRequest(UUID account, String key, String body,
        CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        assertTrue(start.await(10, TimeUnit.SECONDS));
        return post(account, key, body);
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
