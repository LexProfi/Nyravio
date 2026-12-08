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
package ai.evacortex.nyravio.memory;

import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Issues and verifies HMAC-signed operation tokens for management API
 * idempotency. Tokens are stateless — the server can verify authenticity
 * without a database lookup.
 *
 * <p>The signing key is derived from the application signing secret via
 * SHA-256 with a domain-specific salt. This ensures tokens survive
 * restarts and are not interchangeable with other HMAC-based tokens.</p>
 *
 * <p>Token format: {@code base64(nonce.commandType.issuedEpochSeconds.expiresAtEpochSeconds.hmac)}</p>
 *
 * <p>The {@code expiresAt} is computed at issuance time from the configured
 * identity validity period and embedded in the token. Verification checks
 * the embedded expiry, not the current configuration — ensuring that
 * configuration changes cannot retroactively invalidate issued tokens.</p>
 */
@Service
public class MemoryOperationTokenService {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryOperationTokenService.class);

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int NONCE_BYTES = 16;
    private static final String SEPARATOR = ".";

    private final MemoryModuleConfigResolver configResolver;
    private final IdentityProperties identityProperties;
    private final SecretResolutionService secretService;
    private volatile byte[] signingKey;

    @org.springframework.beans.factory.annotation.Autowired
    public MemoryOperationTokenService(MemoryModuleConfigResolver configResolver,
                                        IdentityProperties identityProperties,
                                        SecretResolutionService secretService) {
        this.configResolver = configResolver;
        this.identityProperties = identityProperties;
        this.secretService = secretService;
    }

    @PostConstruct
    void init() {
        String resolved = secretService.resolve(identityProperties.signingSecret());
        byte[] secretBytes = resolved.getBytes(StandardCharsets.UTF_8);
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            sha256.update(secretBytes);
            sha256.update(":memory-operation-token".getBytes(StandardCharsets.UTF_8));
            this.signingKey = sha256.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        } finally {
            Arrays.fill(secretBytes, (byte) 0);
        }
    }

    // Package-private constructor for testing with a known key.
    MemoryOperationTokenService(MemoryModuleConfigResolver configResolver,
                                 byte[] signingKey) {
        this.configResolver = configResolver;
        this.identityProperties = null;
        this.secretService = null;
        this.signingKey = signingKey;
    }

    /**
     * Verified token contents extracted after HMAC validation.
     *
     * @param nonce       unique identifier for this operation
     * @param commandType the operation type this token was issued for
     * @param issuedAt    epoch seconds when the token was issued
     * @param expiresAt   epoch seconds when the token expires (immutable from issuance)
     */
    public record VerifiedToken(String nonce, String commandType,
                                 long issuedAt, long expiresAt) {}

    /**
     * Issues a new operation token for the given tenant, user and command type.
     * The token is self-contained and verifiable without state. The absolute
     * expiry is computed at issuance time and embedded in the token.
     */
    public String issueToken(String tenantId, String userId, String commandType) {
        byte[] nonceBytes = new byte[NONCE_BYTES];
        new SecureRandom().nextBytes(nonceBytes);
        String nonce = HexFormat.of().formatHex(nonceBytes);
        long issuedAt = Instant.now().getEpochSecond();
        long validitySeconds = resolveTokenValiditySeconds(tenantId);
        long expiresAt = issuedAt + validitySeconds;

        String payload = nonce + SEPARATOR + commandType + SEPARATOR
                + issuedAt + SEPARATOR + expiresAt;
        String hmac = computeHmac(payload, tenantId, userId);

        String raw = payload + SEPARATOR + hmac;
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Verifies a token's authenticity and extracts its contents.
     * Returns empty if the token is malformed, tampered with, or expired.
     * Expiry is checked against the embedded absolute timestamp, not config.
     */
    public Optional<VerifiedToken> verifyToken(String token,
                                                String tenantId,
                                                String userId) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            String raw = new String(
                    Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\.", 5);
            if (parts.length != 5) {
                return Optional.empty();
            }
            String nonce = parts[0];
            String commandType = parts[1];
            long issuedAt;
            long expiresAt;
            try {
                issuedAt = Long.parseLong(parts[2]);
                expiresAt = Long.parseLong(parts[3]);
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
            String claimedHmac = parts[4];

            String payload = nonce + SEPARATOR + commandType + SEPARATOR
                    + issuedAt + SEPARATOR + expiresAt;
            String expectedHmac = computeHmac(payload, tenantId, userId);

            if (!constantTimeEquals(expectedHmac, claimedHmac)) {
                log.debug("Operation token HMAC mismatch for tenant={}", tenantId);
                return Optional.empty();
            }

            // Check expiry against the embedded absolute timestamp.
            long now = Instant.now().getEpochSecond();
            if (now < issuedAt || now > expiresAt) {
                log.debug("Operation token expired: now={}, issuedAt={}, expiresAt={}",
                        now, issuedAt, expiresAt);
                return Optional.empty();
            }

            return Optional.of(new VerifiedToken(nonce, commandType, issuedAt, expiresAt));
        } catch (IllegalArgumentException e) {
            // Base64 decode failure
            return Optional.empty();
        }
    }

    private String computeHmac(String payload, String tenantId, String userId) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(signingKey, HMAC_ALGORITHM));
            // Include tenant and user in HMAC input so tokens cannot be reused
            // across tenants or users.
            String hmacInput = tenantId + '\0' + userId + '\0' + payload;
            byte[] hmacBytes = mac.doFinal(
                    hmacInput.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hmacBytes);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC computation failed", e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) {
            return false;
        }
        int result = 0;
        for (int i = 0; i < a.length(); i++) {
            result |= a.charAt(i) ^ b.charAt(i);
        }
        return result == 0;
    }

    private long resolveTokenValiditySeconds(String tenantId) {
        try {
            return configResolver.resolve(tenantId).identityValidityPeriodSeconds();
        } catch (Exception e) {
            return 300L;
        }
    }
}
