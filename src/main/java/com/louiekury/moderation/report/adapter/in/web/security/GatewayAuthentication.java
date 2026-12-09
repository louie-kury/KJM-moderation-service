package com.louiekury.moderation.report.adapter.in.web.security;

import com.louiekury.moderation.report.adapter.in.web.ReportController;
import com.louiekury.moderation.report.adapter.in.web.ReportWebException;
import com.louiekury.moderation.report.adapter.in.web.security.GatewayIdentityVerifier.FailedCheck;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Collections;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class GatewayAuthentication implements WebMvcConfigurer, HandlerInterceptor {
    public static final String VERIFIED_ACCOUNT = "moderation.verifiedAccount";
    private static final Logger LOGGER = LoggerFactory.getLogger(GatewayAuthentication.class);

    private final GatewayIdentityVerifier verifier;

    public GatewayAuthentication(
            @Value("${moderation.gateway.internal-token-secret:${MODERATION_INTERNAL_TOKEN_SECRET:}}") String secret) {
        this.verifier = new GatewayIdentityVerifier(secret, Clock.systemUTC());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method) || !ReportController.class.isAssignableFrom(method.getBeanType())) {
            return true;
        }
        if (!verifier.isConfigured()) {
            throw new ReportWebException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                    "신고 서비스의 인증을 확인할 수 없습니다.");
        }
        var accounts = Collections.list(request.getHeaders("X-Account-Id"));
        var tokens = Collections.list(request.getHeaders("X-Internal-Token"));
        if (accounts.size() != 1) {
            throw unauthorized(request, accounts.isEmpty()
                ? FailedCheck.ACCOUNT_HEADER_MISSING : FailedCheck.ACCOUNT_HEADER_DUPLICATE);
        }
        if (tokens.size() != 1) {
            throw unauthorized(request, tokens.isEmpty()
                ? FailedCheck.INTERNAL_TOKEN_HEADER_MISSING : FailedCheck.INTERNAL_TOKEN_HEADER_DUPLICATE);
        }

        var verification = verifier.verify(accounts.get(0), tokens.get(0));
        if (verification.failure() != null) {
            throw unauthorized(request, verification.failure());
        }
        request.setAttribute(VERIFIED_ACCOUNT, verification.account());
        return true;
    }

    private static ReportWebException unauthorized(HttpServletRequest request, FailedCheck failedCheck) {
        if ("GET".equals(request.getMethod())
            && "/api/report-reasons".equals(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))) {
            LOGGER.info(failedCheck.name());
        }
        return new ReportWebException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "로그인이 필요합니다.");
    }
}
