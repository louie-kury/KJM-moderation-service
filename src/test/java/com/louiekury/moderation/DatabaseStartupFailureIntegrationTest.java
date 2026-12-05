package com.louiekury.moderation;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.SQLException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

class DatabaseStartupFailureIntegrationTest {

    @Test
    @DisplayName("MySQL에 연결할 수 없으면 앱 기동이 실패하고 SQL 연결 오류를 확인할 수 있다")
    void failsToStartWhenMysqlIsUnreachable() throws IOException {
        // Reserve a loopback port without listening for connections.
        try (var reservedPort = new Socket()) {
            reservedPort.bind(new InetSocketAddress("127.0.0.1", 0));
            String url = "jdbc:mysql://127.0.0.1:" + reservedPort.getLocalPort()
                + "/svc_moderation?connectTimeout=500&socketTimeout=500";

            var failure = assertThrows(RuntimeException.class, () -> {
                try (var ignored = new SpringApplicationBuilder(ModerationApplication.class)
                    .web(WebApplicationType.NONE)
                    .run("--spring.datasource.url=" + url,
                        "--spring.datasource.username=fixture-user",
                        "--spring.datasource.password=fixture-password",
                        "--eureka.client.enabled=false")) {
                    // A context returned here means startup unexpectedly succeeded.
                }
            });

            Throwable cause = failure;
            while (cause != null && !(cause instanceof SQLException)) {
                cause = cause.getCause();
            }
            assertTrue(cause instanceof SQLException sql
                && sql.getSQLState() != null && sql.getSQLState().startsWith("08"),
                "Expected a JDBC connection failure in the startup exception");
        }
    }
}
