package com.louiekury.moderation;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class DatabaseStartupFailureIntegrationTest {

    @Test
    @DisplayName("MySQL에 연결할 수 없으면 앱 기동이 실패하고 SQL 연결 오류를 확인할 수 있다")
    void failsToStartWhenMysqlIsUnreachable(CapturedOutput output) throws IOException {
        // Reserve a loopback port without listening for connections.
        try (var reservedPort = new Socket()) {
            reservedPort.bind(new InetSocketAddress("127.0.0.1", 0));
            String url = "jdbc:mysql://127.0.0.1:" + reservedPort.getLocalPort()
                + "/svc_moderation?connectTimeout=500&socketTimeout=500";

            assertThrows(RuntimeException.class, () -> {
                try (var ignored = new SpringApplicationBuilder(ModerationApplication.class)
                    .web(WebApplicationType.NONE)
                    .run("--spring.datasource.url=" + url,
                        "--spring.datasource.username=fixture-user",
                        "--spring.datasource.password=fixture-password",
                        "--moderation.board.base-url=http://127.0.0.1:1",
                        "--eureka.client.enabled=false")) {
                    // A context returned here means startup unexpectedly succeeded.
                }
            });

            assertTrue(output.getAll().contains("Communications link failure"),
                "Expected a JDBC connection failure in the startup log");
        }
    }
}
