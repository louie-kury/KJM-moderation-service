package com.louiekury.moderation.report.adapter.out.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.louiekury.moderation.report.application.port.out.MemberReportTargetLookup.MemberStatus;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;

class MemberStatusLookupTest {
    private static final String KEY = "member-fixture-0123456789abcdef0123456789";
    private static final URI DISCOVERY = URI.create("lb://member-service");
    private final UUID member = UUID.randomUUID();
    private HttpServer server;
    private URI endpoint;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    @DisplayName("공유 키 미지정 시에만 기존 JWT 키를 사용하고 명시된 빈 키는 거절한다")
    void usesLegacyKeyOnlyWhenSharedKeyIsAbsent() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                boolean valid;
                try {
                    var jwt = SignedJWT.parse(exchange.getRequestHeaders().getFirst("X-Internal-Token"));
                    valid = jwt.verify(new MACVerifier(KEY.getBytes(StandardCharsets.UTF_8)));
                } catch (Exception invalid) {
                    valid = false;
                }
                byte[] body = "{\"code\":200,\"data\":{\"status\":\"ACTIVE\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(valid ? 200 : 401, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        assertEquals(MemberStatus.ACTIVE, configuredLookup(null, KEY).findMember(member));
        assertEquals(MemberStatus.ACTIVE, configuredLookup(KEY, KEY + "-legacy").findMember(member));
        assertThrows(IllegalStateException.class, () -> configuredLookup("", KEY).findMember(member));
        assertThrows(IllegalStateException.class, () -> configuredLookup("short", KEY).findMember(member));
        assertEquals(2, calls.get());
    }

    private MemberStatusLookup configuredLookup(String sharedKey, String legacyKey) {
        var env = new MockEnvironment()
            .withProperty("moderation.member.base-url", endpoint.toString())
            .withProperty("INTERNAL_JWT_SECRET", legacyKey);
        if (sharedKey != null) {
            env.setProperty("MODERATION_INTERNAL_TOKEN_SECRET", sharedKey);
        }
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(env);
            context.register(MemberStatusLookup.class);
            context.refresh();
            return context.getBean(MemberStatusLookup.class);
        }
    }

    @Test
    @DisplayName("member-service 탐색 결과로 상태를 조회하고 인스턴스가 사라지면 장애로 처리한다")
    void resolvesMemberServiceOnEachLookup() {
        var balancer = mock(LoadBalancerClient.class);
        var instance = mock(ServiceInstance.class);
        when(instance.getUri()).thenReturn(endpoint);
        when(balancer.choose("member-service")).thenReturn(instance).thenReturn(null);
        var lookup = new MemberStatusLookup(DISCOVERY, KEY, Optional.of(balancer));
        server.createContext("/api/internal/members/" + member + "/status", exchange -> {
            try (exchange) {
                byte[] body = "{\"code\":200,\"data\":{\"status\":\"ACTIVE\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        assertEquals(MemberStatus.ACTIVE, lookup.findMember(member));
        assertThrows(IllegalStateException.class, () -> lookup.findMember(member));
    }

    @Test
    @DisplayName("서명 키가 비어 있거나 짧으면 Member에 요청하지 않는다")
    void rejectsMissingOrShortKeyBeforeSending() {
        var called = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            try (exchange) {
                called.countDown();
                exchange.sendResponseHeaders(401, -1);
            }
        });
        for (String secret : new String[]{"", "short"}) {
            var lookup = new MemberStatusLookup(endpoint, secret, Optional.empty());
            assertThrows(IllegalStateException.class, () -> lookup.findMember(member));
        }
        assertEquals(1, called.getCount());
    }

    @Test
    @DisplayName("Member 응답이 지연되면 제한 시간 안에 조회 실패를 반환한다")
    void timesOutBeforeDelayedMemberResponse() {
        var release = new CountDownLatch(1);
        var received = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            try (exchange) {
                received.countDown();
                release.await(8, TimeUnit.SECONDS);
                exchange.sendResponseHeaders(503, -1);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        var lookup = new MemberStatusLookup(endpoint, KEY, Optional.empty());
        long start = System.nanoTime();
        try {
            assertThrows(IllegalStateException.class, () -> lookup.findMember(member));
            assertEquals(0, received.getCount());
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(7));
        } finally {
            release.countDown();
        }
    }
}
