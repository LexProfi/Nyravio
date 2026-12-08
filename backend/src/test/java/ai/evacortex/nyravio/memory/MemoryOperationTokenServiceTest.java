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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MemoryOperationTokenServiceTest {

    private static final String TENANT = "t1";
    private static final String USER = "u1";

    private MemoryModuleConfigResolver configResolver;
    private MemoryOperationTokenService tokenService;
    private final byte[] testKey = "test-signing-key-32-bytes-long!!".getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void setUp() {
        configResolver = mock(MemoryModuleConfigResolver.class);
        when(configResolver.resolve(any())).thenReturn(defaultConfig());
        tokenService = new MemoryOperationTokenService(configResolver, testKey);
    }

    @Test
    void issueAndVerify_roundTrips() {
        String token = tokenService.issueToken(TENANT, USER, "CREATE");

        Optional<MemoryOperationTokenService.VerifiedToken> verified =
                tokenService.verifyToken(token, TENANT, USER);

        assertThat(verified).isPresent();
        assertThat(verified.get().commandType()).isEqualTo("CREATE");
        assertThat(verified.get().nonce()).isNotBlank();
        assertThat(verified.get().issuedAt()).isPositive();
        assertThat(verified.get().expiresAt())
                .isEqualTo(verified.get().issuedAt() + 300);
    }

    @Test
    void differentTokens_haveDifferentNonces() {
        String token1 = tokenService.issueToken(TENANT, USER, "CREATE");
        String token2 = tokenService.issueToken(TENANT, USER, "CREATE");

        var v1 = tokenService.verifyToken(token1, TENANT, USER);
        var v2 = tokenService.verifyToken(token2, TENANT, USER);

        assertThat(v1).isPresent();
        assertThat(v2).isPresent();
        assertThat(v1.get().nonce()).isNotEqualTo(v2.get().nonce());
    }

    @Test
    void verifyToken_rejectsCrossTenantReuse() {
        String token = tokenService.issueToken(TENANT, USER, "CREATE");

        Optional<MemoryOperationTokenService.VerifiedToken> verified =
                tokenService.verifyToken(token, "other-tenant", USER);

        assertThat(verified).isEmpty();
    }

    @Test
    void verifyToken_rejectsCrossUserReuse() {
        String token = tokenService.issueToken(TENANT, USER, "CREATE");

        Optional<MemoryOperationTokenService.VerifiedToken> verified =
                tokenService.verifyToken(token, TENANT, "other-user");

        assertThat(verified).isEmpty();
    }

    @Test
    void verifyToken_rejectsTamperedToken() {
        String token = tokenService.issueToken(TENANT, USER, "CREATE");
        byte[] decoded = Base64.getUrlDecoder().decode(token);
        decoded[decoded.length / 2] ^= 0xFF;
        String tampered = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(decoded);

        Optional<MemoryOperationTokenService.VerifiedToken> verified =
                tokenService.verifyToken(tampered, TENANT, USER);

        assertThat(verified).isEmpty();
    }

    @Test
    void verifyToken_rejectsNullAndBlank() {
        assertThat(tokenService.verifyToken(null, TENANT, USER)).isEmpty();
        assertThat(tokenService.verifyToken("", TENANT, USER)).isEmpty();
        assertThat(tokenService.verifyToken("   ", TENANT, USER)).isEmpty();
    }

    @Test
    void verifyToken_rejectsMalformedBase64() {
        assertThat(tokenService.verifyToken("not-valid-base64!!!", TENANT, USER)).isEmpty();
    }

    @Test
    void verifyToken_rejectsWrongNumberOfParts() {
        String twoPartsRaw = "nonce.commandType";
        String twoPartsToken = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(twoPartsRaw.getBytes(StandardCharsets.UTF_8));

        assertThat(tokenService.verifyToken(twoPartsToken, TENANT, USER)).isEmpty();
    }

    @Test
    void verifyToken_preservesCommandType() {
        String token = tokenService.issueToken(TENANT, USER, "BATCH_FORGET");

        var verified = tokenService.verifyToken(token, TENANT, USER);

        assertThat(verified).isPresent();
        assertThat(verified.get().commandType()).isEqualTo("BATCH_FORGET");
    }

    @Test
    void verifyToken_differentSigningKey_rejects() {
        byte[] otherKey = "another-key-32-bytes-long-here!!".getBytes(StandardCharsets.UTF_8);
        var otherService = new MemoryOperationTokenService(configResolver, otherKey);
        String token = tokenService.issueToken(TENANT, USER, "CREATE");

        Optional<MemoryOperationTokenService.VerifiedToken> verified =
                otherService.verifyToken(token, TENANT, USER);

        assertThat(verified).isEmpty();
    }

    // ── Violation reproduction (Section 4) ────────────────────────────

    @Nested
    class IdentityContractViolations {

        /**
         * Verifies that a config change does not retroactively invalidate a
         * previously issued token. The embedded expiresAt is authoritative.
         */
        @Test
        void configChangeDoesNotRetroactivelyInvalidateToken() throws Exception {
            // Token issued 200s ago with embedded expiresAt = issuedAt + 300
            long issuedAt = Instant.now().getEpochSecond() - 200;
            long expiresAt = issuedAt + 300;
            String token = buildTokenWithIssuedAtAndExpiry("CREATE", issuedAt, expiresAt);

            // With original validity (300s): within window → valid
            when(configResolver.resolve(any())).thenReturn(configWithValidity(300));
            assertThat(tokenService.verifyToken(token, TENANT, USER))
                    .as("Token within original validity window should verify")
                    .isPresent();
            assertThat(tokenService.verifyToken(token, TENANT, USER).get().expiresAt())
                    .isEqualTo(expiresAt);

            // Config shortened to 100s: embedded expiry is still issuedAt+300 → still valid
            when(configResolver.resolve(any())).thenReturn(configWithValidity(100));
            assertThat(tokenService.verifyToken(token, TENANT, USER))
                    .as("FIX: config change must not retroactively invalidate token")
                    .isPresent();
        }

        /**
         * Verifies that a token with an embedded expiresAt in the past is
         * rejected regardless of current configuration.
         */
        @Test
        void expiredEmbeddedTimestampRejectsToken() throws Exception {
            // Token issued 400s ago with embedded expiresAt = issuedAt + 300 = 100s ago
            long issuedAt = Instant.now().getEpochSecond() - 400;
            long expiresAt = issuedAt + 300;
            String token = buildTokenWithIssuedAtAndExpiry("CREATE", issuedAt, expiresAt);

            // Even with long config validity, embedded expiry is authoritative
            when(configResolver.resolve(any())).thenReturn(configWithValidity(600));
            assertThat(tokenService.verifyToken(token, TENANT, USER))
                    .as("Token past embedded expiresAt must be rejected")
                    .isEmpty();
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    /**
     * Constructs a valid 5-part token with specific issuedAt and expiresAt,
     * using the known test signing key to replicate the HMAC computation.
     */
    private String buildTokenWithIssuedAtAndExpiry(
            String commandType, long issuedAt, long expiresAt) throws Exception {
        String nonce = HexFormat.of().formatHex(new byte[16]);
        String payload = nonce + "." + commandType + "." + issuedAt + "." + expiresAt;
        String hmacInput = TENANT + '\0' + USER + '\0' + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(testKey, "HmacSHA256"));
        String hmac = HexFormat.of().formatHex(
                mac.doFinal(hmacInput.getBytes(StandardCharsets.UTF_8)));
        String raw = payload + "." + hmac;
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static MemoryModuleConfig defaultConfig() {
        return configWithValidity(300);
    }

    private static MemoryModuleConfig configWithValidity(long identityValiditySeconds) {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2, 1.5, 0.92,
                120, 300, identityValiditySeconds, 500, true, "instruction", "opening", "");
    }
}
