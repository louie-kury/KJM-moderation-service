package com.louiekury.moderation.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.annotations.servers.Server;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@OpenAPIDefinition(
        info = @Info(title = "Moderation Service API", version = "v1",
                description = "Gateway를 통해 호출하는 게시글 신고 API입니다. 서비스 직접 호출에서는 내부 인증을 검증합니다."),
        servers = @Server(url = "/moderation-service", description = "Gateway의 신고 서비스 경로"))
@SecurityScheme(name = "bearerAuth", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT",
        description = "Auth가 발급한 사용자 액세스 토큰을 입력하세요. Gateway가 Auth의 JWKS로 서명을 검증합니다.")
public class OpenApiConfiguration {
}
