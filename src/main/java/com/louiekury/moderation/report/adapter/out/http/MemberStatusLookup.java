package com.louiekury.moderation.report.adapter.out.http;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.louiekury.moderation.report.application.port.out.MemberReportTargetLookup;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class MemberStatusLookup implements MemberReportTargetLookup {
    private static final String ISSUER = "moderation-service";
    private static final String MEMBER = "member-service";

    private final URI baseUrl;
    private final Optional<LoadBalancerClient> loadBalancer;
    private final byte[] key;
    private final RestClient client;

    public MemberStatusLookup(@Value("${moderation.member.base-url}") URI baseUrl,
                              @Value("${MODERATION_INTERNAL_TOKEN_SECRET:${INTERNAL_JWT_SECRET:}}") String secret,
                              Optional<LoadBalancerClient> loadBalancer) {
        this.baseUrl = baseUrl;
        this.loadBalancer = loadBalancer;
        this.key = secret.isBlank() ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().requestFactory(requests).build();
    }

    @Override
    public MemberStatus findMember(UUID memberId) {
        try {
            URI endpoint = memberService().resolve("/api/internal/members/" + memberId + "/status");
            return client.get().uri(endpoint).accept(MediaType.APPLICATION_JSON)
                .header("X-Internal-Token", serviceToken())
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status != 200 && status != 404) {
                        throw unavailable();
                    }
                    return readStatus(status, response.bodyTo(MemberResponse.class));
                });
        } catch (JOSEException | RuntimeException failure) {
            // Discovery, signing and HTTP errors must not expose the internal request or response.
            throw unavailable();
        }
    }

    private URI memberService() {
        if (!"lb".equals(baseUrl.getScheme())) {
            return baseUrl;
        }
        return loadBalancer.map(client -> client.choose(MEMBER))
            .map(instance -> instance.getUri()).orElseThrow(MemberStatusLookup::unavailable);
    }

    private String serviceToken() throws JOSEException {
        Instant now = Instant.now();
        var claims = new JWTClaimsSet.Builder()
            .issuer(ISSUER).subject(ISSUER).audience(MEMBER)
            .claim("scope", "member-status:read")
            .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60))).build();
        var token = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        token.sign(new MACSigner(key));
        return token.serialize();
    }

    private static MemberStatus readStatus(int status, MemberResponse body) {
        if (body == null || !Integer.valueOf(status).equals(body.code())) {
            throw unavailable();
        }
        if (status == 404 && "MEMBER_NOT_FOUND".equals(body.errorCode())) {
            return MemberStatus.NOT_FOUND;
        }
        if (status != 200 || body.errorCode() != null || body.data() == null || body.data().status() == null) {
            throw unavailable();
        }
        return switch (body.data().status()) {
            case "ACTIVE" -> MemberStatus.ACTIVE;
            case "WITHDRAWN" -> MemberStatus.WITHDRAWN;
            case "SUSPENDED" -> MemberStatus.SUSPENDED;
            default -> throw unavailable();
        };
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("회원 상태를 확인할 수 없습니다.");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MemberResponse(Object code, String errorCode, MemberData data) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record MemberData(String status) {}
}
