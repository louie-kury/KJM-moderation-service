package com.louiekury.moderation.report.adapter.out.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BoardPostLookupTest {

    private static final UUID POST = UUID.fromString("de305d54-75b4-431b-adb2-eb6b9e546014");
    private static final UUID AUTHOR = UUID.fromString("c4cf58e5-de1b-4d6e-a552-e8ed851747c9");
    private static final String PRIVATE_CONTENT = "board-response-content";
    private HttpServer board;
    private BoardPostLookup lookup;

    @BeforeEach
    void startBoard() throws IOException {
        board = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        board.start();
        lookup = new BoardPostLookup(baseUrl(board.getAddress().getPort()));
    }

    @AfterEach
    void stopBoard() {
        board.stop(0);
    }

    @Test
    void readsAuthorMemberUuidFromPublicDetailForTheRequestedPost() {
        respond(200, detail(POST, AUTHOR.toString()));
        assertEquals(Optional.of(AUTHOR), lookup.findAuthor(POST));
    }

    @Test
    void treatsAnUnavailablePostAsMissingWhenBoardReturns404() {
        respond(404, "{}");
        assertEquals(Optional.empty(), lookup.findAuthor(POST));
    }

    @Test
    void failsOnServerErrorWithoutIncludingResponseContent() {
        respond(503, PRIVATE_CONTENT);
        assertLookupFailure();
    }

    @Test
    void failsWhenBoardReturnsAnotherPost() {
        respond(200, detail(UUID.randomUUID(), AUTHOR.toString()));
        assertLookupFailure();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "null", "board-response-content"})
    void failsOnIncompleteOrMalformedSuccessBody(String body) {
        respond(200, body);
        assertLookupFailure();
    }

    @Test
    void failsOnAnInvalidAuthorId() {
        respond(200, detail(POST, "not-a-uuid"));
        assertLookupFailure();
    }

    @Test
    void failsWhenBoardCannotBeReached() throws IOException {
        try (Socket reserved = new Socket()) {
            reserved.bind(new InetSocketAddress("127.0.0.1", 0));
            var unavailable = new BoardPostLookup(baseUrl(reserved.getLocalPort()));
            assertThrows(IllegalStateException.class, () -> unavailable.findAuthor(POST));
        }
    }

    @Test
    void failsWhenBoardDelaysItsResponseHeadersPastTheReadTimeout() {
        var requestReceived = new CountDownLatch(1);
        var releaseHeaders = new CountDownLatch(1);
        board.createContext("/api/posts/" + POST, exchange -> {
            try (exchange) {
                requestReceived.countDown();
                if (!releaseHeaders.await(6, TimeUnit.SECONDS)) {
                    exchange.sendResponseHeaders(404, -1);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });

        long start = System.nanoTime();
        try {
            assertLookupFailure();
            assertEquals(0, requestReceived.getCount(), "Board must receive the request");
            assertTrue(System.nanoTime() - start >= TimeUnit.SECONDS.toNanos(2),
                "The client must wait for the pending response");
        } finally {
            releaseHeaders.countDown();
        }
    }

    private void assertLookupFailure() {
        var failure = assertThrows(IllegalStateException.class, () -> lookup.findAuthor(POST));
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            assertFalse(String.valueOf(cause.getMessage()).contains(PRIVATE_CONTENT));
        }
    }

    private void respond(int status, String body) {
        board.createContext("/", exchange -> {
            try (exchange) {
                if (!"GET".equals(exchange.getRequestMethod())
                    || !("/api/posts/" + POST).equals(exchange.getRequestURI().toString())) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                byte[] response = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            }
        });
    }

    private static URI baseUrl(int port) {
        return URI.create("http://127.0.0.1:" + port);
    }

    private static String detail(UUID post, String author) {
        return """
            {"status":200,"data":{"postUuid":"%s","author":{"memberUuid":"%s"},"content":"%s"}}
            """.formatted(post, author, PRIVATE_CONTENT);
    }
}
