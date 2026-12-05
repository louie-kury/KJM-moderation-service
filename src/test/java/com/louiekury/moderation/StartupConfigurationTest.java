package com.louiekury.moderation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.cloud.netflix.eureka.EurekaClientConfigBean;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class StartupConfigurationTest {

    @Test
    @DisplayName("팀 환경변수의 JDBC URL과 자격 정보를 그대로 사용한다")
    void usesTheDatabaseConnectionSuppliedByCompose() {
        String jdbcUrl = "jdbc:mysql://db.example.test:3310/svc_moderation?serverTimezone=UTC";
        var environment = loadConfiguration(Map.of(
            "MYSQL_URL", jdbcUrl,
            "MYSQL_USERNAME", "fixture-user",
            "MYSQL_PASSWORD", "fixture-password"
        ));

        assertEquals(jdbcUrl, environment.getRequiredProperty("spring.datasource.url"));
        assertEquals("fixture-user", environment.getRequiredProperty("spring.datasource.username"));
        assertEquals("fixture-password", environment.getRequiredProperty("spring.datasource.password"));
        assertFalse(environment.getProperty("spring.flyway.baseline-on-migrate", Boolean.class, false));
    }

    @Test
    @DisplayName("추가 프로필 없이 팀 Eureka에 신고 서비스 이름과 호스트를 등록하고 문서 경로를 제공한다")
    void usesTheTeamRegistryAndDocumentPathWithoutAProfile() {
        String registry = "http://registry.example.test:8761/eureka/";
        var environment = loadConfiguration(Map.of(
            "EUREKA_SERVER_URL", registry,
            "EUREKA_INSTANCE_HOSTNAME", "moderation-service"
        ));
        var client = Binder.get(environment).bind("eureka.client", EurekaClientConfigBean.class)
            .orElseGet(EurekaClientConfigBean::new);

        assertTrue(client.isEnabled());
        assertTrue(client.shouldRegisterWithEureka());
        assertEquals(registry, client.getServiceUrl().get("defaultZone"));
        assertEquals("moderation-service", environment.getRequiredProperty("spring.application.name"));
        assertEquals("moderation-service", environment.getRequiredProperty("eureka.instance.hostname"));
        assertEquals("/api/docs", environment.getRequiredProperty("springdoc.api-docs.path"));
    }

    @Test
    @DisplayName("격리 로컬 기동에서는 표준 환경변수로 Eureka를 끌 수 있다")
    void disablesEurekaForStandaloneStartup() {
        var environment = loadConfiguration(Map.of("EUREKA_CLIENT_ENABLED", "false"));
        var client = Binder.get(environment).bind("eureka.client", EurekaClientConfigBean.class)
            .orElseThrow(() -> new AssertionError("Eureka 클라이언트 설정을 읽을 수 없습니다."));

        assertFalse(client.isEnabled());
    }

    private static StandardEnvironment loadConfiguration(Map<String, Object> variables) {
        var environment = new StandardEnvironment();
        var sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        sources.replace(name, new SystemEnvironmentPropertySource(name, variables));
        sources.addFirst(new MapPropertySource("testConfigLocation",
            Map.of("spring.config.location", "optional:classpath:/")));
        ConfigDataEnvironmentPostProcessor.applyTo(environment);
        return environment;
    }
}
