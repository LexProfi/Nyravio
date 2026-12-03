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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.secret.SecretResolutionService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class TokenServiceTest {

    @Autowired
    private TokenService tokenService;

    @Test
    void issueAndValidateAccessToken() {
        TokenPair pair = tokenService.issueTokens("user-1", "tenant-a", Role.USER, 0);

        assertThat(pair.accessToken()).isNotBlank();
        assertThat(pair.refreshToken()).isNotBlank();
        assertThat(pair.expiresIn()).isEqualTo(300);

        TokenClaims claims = tokenService.validate(pair.accessToken());
        assertThat(claims).isNotNull();
        assertThat(claims.subject()).isEqualTo("user-1");
        assertThat(claims.tenantId()).isEqualTo("tenant-a");
        assertThat(claims.role()).isEqualTo(Role.USER);
        assertThat(claims.tokenType()).isEqualTo(TokenType.ACCESS);
        assertThat(claims.jti()).isNotBlank();
    }

    @Test
    void issueAndValidateRefreshToken() {
        TokenPair pair = tokenService.issueTokens("user-2", "tenant-b", Role.ADMIN, 0);

        TokenClaims claims = tokenService.validate(pair.refreshToken());
        assertThat(claims).isNotNull();
        assertThat(claims.subject()).isEqualTo("user-2");
        assertThat(claims.tenantId()).isEqualTo("tenant-b");
        assertThat(claims.role()).isEqualTo(Role.ADMIN);
        assertThat(claims.tokenType()).isEqualTo(TokenType.REFRESH);
    }

    @Test
    void validateRejectsGarbage() {
        assertThat(tokenService.validate("not-a-jwt")).isNull();
    }

    @Test
    void validateRejectsEmptyString() {
        assertThat(tokenService.validate("")).isNull();
    }

    @Test
    void validateRejectsTamperedToken() {
        TokenPair pair = tokenService.issueTokens("user-3", "tenant-c", Role.USER, 0);
        String original = pair.accessToken();
        char last = original.charAt(original.length() - 1);
        char replacement = (last == 'A') ? 'B' : 'A';
        String tampered = original.substring(0, original.length() - 1) + replacement;
        assertThat(tokenService.validate(tampered)).isNull();
    }

    @Test
    void eachTokenHasUniqueJti() {
        TokenPair pair1 = tokenService.issueTokens("user-1", "tenant-a", Role.USER, 0);
        TokenPair pair2 = tokenService.issueTokens("user-1", "tenant-a", Role.USER, 0);

        TokenClaims claims1 = tokenService.validate(pair1.accessToken());
        TokenClaims claims2 = tokenService.validate(pair2.accessToken());

        assertThat(claims1.jti()).isNotEqualTo(claims2.jti());
    }

    @Test
    void accessAndRefreshTokensHaveDifferentJtis() {
        TokenPair pair = tokenService.issueTokens("user-1", "tenant-a", Role.USER, 0);

        TokenClaims accessClaims = tokenService.validate(pair.accessToken());
        TokenClaims refreshClaims = tokenService.validate(pair.refreshToken());

        assertThat(accessClaims.jti()).isNotEqualTo(refreshClaims.jti());
    }

    @Test
    void securityEpochRoundTrip() {
        TokenPair pair = tokenService.issueTokens("user-epoch", "tenant-e", Role.USER, 42);

        TokenClaims accessClaims = tokenService.validate(pair.accessToken());
        assertThat(accessClaims).isNotNull();
        assertThat(accessClaims.securityEpoch()).isEqualTo(42);

        TokenClaims refreshClaims = tokenService.validate(pair.refreshToken());
        assertThat(refreshClaims).isNotNull();
        assertThat(refreshClaims.securityEpoch()).isEqualTo(42);
    }

    @Test
    void zeroEpochIsDefaultForLegacyTokens() {
        TokenPair pair = tokenService.issueTokens("user-legacy", "tenant-l", Role.USER, 0);

        TokenClaims claims = tokenService.validate(pair.accessToken());
        assertThat(claims).isNotNull();
        assertThat(claims.securityEpoch()).isEqualTo(0);
    }

    @Test
    void tokenServiceFailsWithoutSigningSecret() {
        IdentityProperties badProps = new IdentityProperties(null, 300, 3600, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null);
        SecretResolutionService secretService = new SecretResolutionService(
                List.of(), new ai.evacortex.nyravio.secret.SecretProperties(false));
        TokenService badService = new TokenService(badProps, secretService);

        assertThatThrownBy(badService::init)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("signing-secret is required");
    }
}
