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
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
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

    private static MemoryModuleConfig defaultConfig() {
        return new MemoryModuleConfig(
                MemoryModuleConfig.ConfigState.ACTIVE, true, true, 500, 10, 0.2, 1.5, 0.92,
                120, 300, 300, 500, true, "instruction", "opening", "");
    }
}
