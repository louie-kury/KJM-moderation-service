package com.louiekury.moderation.report.adapter.in.web.security;

import com.louiekury.moderation.report.adapter.in.web.ReportController;
import com.louiekury.moderation.report.adapter.in.web.ReportWebException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Collections;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class GatewayAuthentication implements WebMvcConfigurer, HandlerInterceptor {
    public static final String VERIFIED_ACCOUNT = "moderation.verifiedAccount";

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
        var account = verifier.verify(singleHeader(request, "X-Account-Id"), singleHeader(request, "X-Internal-Token"))
                .orElseThrow(() -> new ReportWebException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                        "로그인이 필요합니다."));
        request.setAttribute(VERIFIED_ACCOUNT, account);
        return true;
    }

    private static String singleHeader(HttpServletRequest request, String name) {
        var values = Collections.list(request.getHeaders(name));
        return values.size() == 1 ? values.get(0) : null;
    }
}
