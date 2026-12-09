package com.louiekury.moderation.report.adapter.in.web.security;

import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

final class GatewayIdentityVerifier {
    private static final Duration MAX_TOKEN_LIFETIME = Duration.ofSeconds(300);
    private static final Duration ISSUED_AT_SKEW = Duration.ofSeconds(5);

    private final Clock clock;
    private final NimbusJwtDecoder decoder;

    GatewayIdentityVerifier(String secret, Clock clock) {
        this.clock = clock;
        this.decoder = secret == null || secret.isEmpty() ? null : newDecoder(secret, clock);
    }

    boolean isConfigured() {
        return decoder != null;
    }

    Verification verify(String accountId, String token) {
        if (accountId == null) {
            return failed(FailedCheck.ACCOUNT_HEADER_MISSING);
        }
        if (token == null) {
            return failed(FailedCheck.INTERNAL_TOKEN_HEADER_MISSING);
        }
        if (token.isBlank()) {
            return failed(FailedCheck.TOKEN_READ_OR_SIGNATURE_INVALID);
        }
        UUID accountUuid;
        try {
            accountUuid = UUID.fromString(accountId);
        } catch (IllegalArgumentException invalidAccount) {
            return failed(FailedCheck.TOKEN_ACCOUNT_INVALID);
        }
        if (!accountUuid.toString().equalsIgnoreCase(accountId)) {
            return failed(FailedCheck.TOKEN_ACCOUNT_INVALID);
        }
        try {
            Jwt jwt = decoder.decode(token);
            // Nimbus can normalize an audience string and truncate or overflow NumericDate values.
            var claims = SignedJWT.parse(jwt.getTokenValue()).getPayload().toJSONObject();
            if (claims == null) {
                return failed(FailedCheck.TOKEN_READ_OR_SIGNATURE_INVALID);
            }
            if (!"gateway".equals(claims.get(JwtClaimNames.ISS))) {
                return failed(FailedCheck.TOKEN_ISSUER_INVALID);
            }
            if (!List.of("moderation-service").equals(claims.get(JwtClaimNames.AUD))) {
                return failed(FailedCheck.TOKEN_AUDIENCE_INVALID);
            }
            if (!accountId.equals(claims.get(JwtClaimNames.SUB)) || !accountId.equals(claims.get("accountId"))) {
                return failed(FailedCheck.TOKEN_ACCOUNT_INVALID);
            }
            if (!(claims.get(JwtClaimNames.JTI) instanceof String tokenId)
                || !UUID.fromString(tokenId).toString().equalsIgnoreCase(tokenId)) {
                return failed(FailedCheck.TOKEN_READ_OR_SIGNATURE_INVALID);
            }
            Instant issuedAt = jwt.getIssuedAt();
            if (!matchesEpochSecond(claims.get(JwtClaimNames.IAT), issuedAt)) {
                return failed(FailedCheck.TOKEN_ISSUED_AT_INVALID);
            }
            Instant expiresAt = jwt.getExpiresAt();
            if (!matchesEpochSecond(claims.get(JwtClaimNames.EXP), expiresAt)) {
                return failed(FailedCheck.TOKEN_EXPIRY_INVALID);
            }
            Instant now = clock.instant();
            if (issuedAt.isAfter(now.plus(ISSUED_AT_SKEW))) {
                return failed(FailedCheck.TOKEN_ISSUED_AT_INVALID);
            }
            if (!expiresAt.isAfter(now) || !expiresAt.isAfter(issuedAt)
                || Duration.between(issuedAt, expiresAt).compareTo(MAX_TOKEN_LIFETIME) > 0) {
                return failed(FailedCheck.TOKEN_EXPIRY_INVALID);
            }
            return new Verification(accountUuid, null);
        } catch (JwtValidationException invalidTime) {
            // The decoder only runs the timestamp validator after constructing the JWT.
            return failed(FailedCheck.TOKEN_TIME_INVALID);
        } catch (JwtException | IllegalArgumentException | ParseException invalidToken) {
            return failed(FailedCheck.TOKEN_READ_OR_SIGNATURE_INVALID);
        }
    }

    private static boolean matchesEpochSecond(Object raw, Instant timestamp) {
        return raw instanceof Long epochSecond && timestamp != null && epochSecond == timestamp.getEpochSecond();
    }

    private static Verification failed(FailedCheck failure) {
        return new Verification(null, failure);
    }

    private static NimbusJwtDecoder newDecoder(String secret, Clock clock) {
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        if (key.length < 32) {
            throw new IllegalArgumentException("MODERATION_INTERNAL_TOKEN_SECRET must be at least 32 UTF-8 bytes");
        }

        MacAlgorithm algorithm = MacAlgorithm.HS256;
        if (key.length >= 64) {
            algorithm = MacAlgorithm.HS512;
        } else if (key.length >= 48) {
            algorithm = MacAlgorithm.HS384;
        }
        String keyAlgorithm = switch (algorithm) {
            case HS256 -> "HmacSHA256";
            case HS384 -> "HmacSHA384";
            case HS512 -> "HmacSHA512";
        };
        NimbusJwtDecoder decoder = NimbusJwtDecoder
            .withSecretKey(new SecretKeySpec(key, keyAlgorithm))
            .macAlgorithm(algorithm)
            .build();
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(timestamps);
        return decoder;
    }

    enum FailedCheck {
        ACCOUNT_HEADER_MISSING,
        ACCOUNT_HEADER_DUPLICATE,
        INTERNAL_TOKEN_HEADER_MISSING,
        INTERNAL_TOKEN_HEADER_DUPLICATE,
        TOKEN_READ_OR_SIGNATURE_INVALID,
        TOKEN_ISSUER_INVALID,
        TOKEN_AUDIENCE_INVALID,
        TOKEN_ACCOUNT_INVALID,
        TOKEN_TIME_INVALID,
        TOKEN_ISSUED_AT_INVALID,
        TOKEN_EXPIRY_INVALID
    }

    record Verification(UUID account, FailedCheck failure) {}
}
