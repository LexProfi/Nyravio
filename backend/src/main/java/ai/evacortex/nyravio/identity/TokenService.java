/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.identity;

import ai.evacortex.nyravio.secret.SecretResolutionService;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Date;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenService.class);
    private static final String CLAIM_TENANT = "tenant";
    private static final String CLAIM_ROLE = "role";
    private static final String CLAIM_TOKEN_TYPE = "type";
    private static final String CLAIM_SECURITY_EPOCH = "sep";
    private static final String CLAIM_SESSION_ID = "sid";
    private static final int MIN_SECRET_BYTES = 32;
    private static final String ISSUER = "nyravio";
    private static final String AUDIENCE = "nyravio";

    private final IdentityProperties properties;
    private final SecretResolutionService secretService;

    private volatile JWSSigner signer;
    private volatile JWSVerifier verifier;
    private volatile JWSAlgorithm algorithm;

    public TokenService(IdentityProperties properties, SecretResolutionService secretService) {
        this.properties = properties;
        this.secretService = secretService;
    }

    @PostConstruct
    void init() {
        String secretRef = properties.signingSecret();
        if (secretRef == null || secretRef.isBlank()) {
            throw new IllegalStateException(
                    "nyravio.identity.signing-secret is required — the application cannot start without it");
        }
        String resolved = secretService.resolve(secretRef);
        byte[] secretBytes = resolved.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "Token signing secret must be at least " + MIN_SECRET_BYTES + " bytes");
        }
        this.algorithm = selectAlgorithm(secretBytes.length);
        try {
            this.signer = new MACSigner(secretBytes);
            this.verifier = new MACVerifier(secretBytes);
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to initialize JWT signing", e);
        } finally {
            Arrays.fill(secretBytes, (byte) 0);
        }
        log.info("Token signing initialized ({})", algorithm.getName());
    }

    public TokenPair issueTokens(String userId, String tenantId, Role role, long securityEpoch) {
        return issueTokens(userId, tenantId, role, securityEpoch, null);
    }

    public TokenPair issueTokens(String userId, String tenantId, Role role, long securityEpoch,
                                 String sessionId) {
        return issueTokens(userId, tenantId, role, securityEpoch, sessionId,
                UUID.randomUUID().toString(), UUID.randomUUID().toString());
    }

    public TokenPair issueTokens(String userId, String tenantId, Role role, long securityEpoch,
                                 String sessionId, String accessJti, String refreshJti) {
        Instant now = Instant.now();
        Instant accessExpiresAt = now.plusSeconds(properties.accessTokenSeconds());
        Instant refreshExpiresAt = now.plusSeconds(properties.refreshTokenSeconds());

        String accessToken = buildToken(userId, tenantId, role, TokenType.ACCESS,
                accessJti, now, Duration.ofSeconds(properties.accessTokenSeconds()), securityEpoch, sessionId);
        String refreshToken = buildToken(userId, tenantId, role, TokenType.REFRESH,
                refreshJti, now, Duration.ofSeconds(properties.refreshTokenSeconds()), securityEpoch, sessionId);

        return new TokenPair(accessToken, refreshToken, properties.accessTokenSeconds(),
                accessJti, refreshJti, accessExpiresAt, refreshExpiresAt);
    }

    public String issuePendingMfaToken(String userId, String tenantId, Role role) {
        Instant now = Instant.now();
        String jti = UUID.randomUUID().toString();
        return buildToken(userId, tenantId, role, TokenType.PENDING_MFA,
                jti, now, Duration.ofSeconds(properties.pendingMfaTokenSeconds()), 0, null);
    }

    public TokenClaims validate(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!jwt.verify(verifier)) {
                log.debug("JWT signature verification failed");
                return null;
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();

            Date expiration = claims.getExpirationTime();
            if (expiration == null || Instant.now().isAfter(expiration.toInstant())) {
                log.debug("JWT expired");
                return null;
            }

            String issuer = claims.getIssuer();
            if (!ISSUER.equals(issuer)) {
                log.debug("JWT issuer mismatch");
                return null;
            }

            List<String> audience = claims.getAudience();
            if (audience == null || !audience.contains(AUDIENCE)) {
                log.debug("JWT audience mismatch");
                return null;
            }

            String subject = claims.getSubject();
            String tenantId = claims.getStringClaim(CLAIM_TENANT);
            String roleStr = claims.getStringClaim(CLAIM_ROLE);
            String typeStr = claims.getStringClaim(CLAIM_TOKEN_TYPE);
            String jti = claims.getJWTID();

            if (subject == null || tenantId == null || roleStr == null || typeStr == null || jti == null) {
                log.debug("JWT missing required claims");
                return null;
            }

            Role role = Role.valueOf(roleStr);
            TokenType tokenType = TokenType.valueOf(typeStr);
            Long epochClaim = claims.getLongClaim(CLAIM_SECURITY_EPOCH);
            long securityEpoch = epochClaim != null ? epochClaim : 0;
            String sessionId = claims.getStringClaim(CLAIM_SESSION_ID);
            return new TokenClaims(subject, tenantId, role, tokenType, jti, expiration.toInstant(), securityEpoch, sessionId);
        } catch (ParseException | IllegalArgumentException e) {
            log.debug("JWT parse/validation error: {}", e.getMessage());
            return null;
        } catch (JOSEException e) {
            log.warn("JWT verification error", e);
            return null;
        }
    }

    static JWSAlgorithm selectAlgorithm(int secretLengthBytes) {
        if (secretLengthBytes >= 64) return JWSAlgorithm.HS512;
        if (secretLengthBytes >= 48) return JWSAlgorithm.HS384;
        return JWSAlgorithm.HS256;
    }

    private String buildToken(String userId, String tenantId, Role role, TokenType type,
                              String jti, Instant issuedAt, Duration lifetime, long securityEpoch,
                              String sessionId) {
        try {
            JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                    .subject(userId)
                    .issuer(ISSUER)
                    .audience(AUDIENCE)
                    .jwtID(jti)
                    .claim(CLAIM_TENANT, tenantId)
                    .claim(CLAIM_ROLE, role.name())
                    .claim(CLAIM_TOKEN_TYPE, type.name())
                    .claim(CLAIM_SECURITY_EPOCH, securityEpoch)
                    .issueTime(Date.from(issuedAt))
                    .expirationTime(Date.from(issuedAt.plus(lifetime)));
            if (sessionId != null) {
                builder.claim(CLAIM_SESSION_ID, sessionId);
            }
            JWTClaimsSet claims = builder.build();

            SignedJWT jwt = new SignedJWT(new JWSHeader(algorithm), claims);
            jwt.sign(signer);
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to sign JWT", e);
        }
    }
}
