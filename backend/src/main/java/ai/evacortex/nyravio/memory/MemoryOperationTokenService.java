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

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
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
 * <p>The signing key is generated in memory on startup. After a restart,
 * previously issued tokens become unverifiable. This is acceptable:
 * management API operations use optimistic locking as the primary
 * concurrency guard; operation tokens provide lost-response recovery,
 * not strict at-most-once semantics.</p>
 *
 * <p>Token format: {@code base64(nonce.commandType.issuedEpochSeconds.hmac)}</p>
 */
@Service
public class MemoryOperationTokenService {

    private static final Logger log =
            LoggerFactory.getLogger(MemoryOperationTokenService.class);

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int NONCE_BYTES = 16;
    private static final String SEPARATOR = ".";

    private final byte[] signingKey;
    private final MemoryModuleConfigResolver configResolver;

    @org.springframework.beans.factory.annotation.Autowired
    public MemoryOperationTokenService(MemoryModuleConfigResolver configResolver) {
        this.configResolver = configResolver;
        this.signingKey = new byte[32];
        new SecureRandom().nextBytes(this.signingKey);
    }

    // Package-private constructor for testing with a known key.
    MemoryOperationTokenService(MemoryModuleConfigResolver configResolver,
                                 byte[] signingKey) {
        this.configResolver = configResolver;
        this.signingKey = signingKey;
    }

    /**
     * Verified token contents extracted after HMAC validation.
     *
     * @param nonce       unique identifier for this operation
     * @param commandType the operation type this token was issued for
     * @param issuedAt    epoch seconds when the token was issued
     */
    public record VerifiedToken(String nonce, String commandType, long issuedAt) {}

    /**
     * Issues a new operation token for the given tenant, user and command type.
     * The token is self-contained and verifiable without state.
     */
    public String issueToken(String tenantId, String userId, String commandType) {
        byte[] nonceBytes = new byte[NONCE_BYTES];
        new SecureRandom().nextBytes(nonceBytes);
        String nonce = HexFormat.of().formatHex(nonceBytes);
        long issuedAt = Instant.now().getEpochSecond();

        String payload = nonce + SEPARATOR + commandType + SEPARATOR + issuedAt;
        String hmac = computeHmac(payload, tenantId, userId);

        String raw = payload + SEPARATOR + hmac;
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Verifies a token's authenticity and extracts its contents.
     * Returns empty if the token is malformed, tampered with, or expired.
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
            String[] parts = raw.split("\\.", 4);
            if (parts.length != 4) {
                return Optional.empty();
            }
            String nonce = parts[0];
            String commandType = parts[1];
            long issuedAt;
            try {
                issuedAt = Long.parseLong(parts[2]);
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
            String claimedHmac = parts[3];

            String payload = nonce + SEPARATOR + commandType + SEPARATOR + issuedAt;
            String expectedHmac = computeHmac(payload, tenantId, userId);

            if (!constantTimeEquals(expectedHmac, claimedHmac)) {
                log.debug("Operation token HMAC mismatch for tenant={}", tenantId);
                return Optional.empty();
            }

            // Check expiry using configured identity validity period.
            long validitySeconds = resolveTokenValiditySeconds(tenantId);
            long age = Instant.now().getEpochSecond() - issuedAt;
            if (age < 0 || age > validitySeconds) {
                log.debug("Operation token expired: age={}s, validity={}s",
                        age, validitySeconds);
                return Optional.empty();
            }

            return Optional.of(new VerifiedToken(nonce, commandType, issuedAt));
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
