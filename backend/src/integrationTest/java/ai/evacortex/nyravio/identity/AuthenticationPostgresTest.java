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

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import jakarta.servlet.http.Cookie;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.support.TransactionTemplate;

class AuthenticationPostgresTest extends PostgresIntegrationTestBase {
    private static final String TENANT = "test-tenant";
    private static final String CLIENT_ADDRESS = "192.0.2.31";
    private static final String PASSWORD = "local-test-password1";

    @Autowired AuthController auth;
    @Autowired SessionAuthenticationService sessionAuth;
    @Autowired AuditRepository audit;
    @Autowired MfaController mfa;
    @Autowired UserRepository users;
    @Autowired TenantRepository tenants;
    @Autowired SessionRepository sessions;
    @Autowired TokenRevocationRepository revocations;
    @Autowired TokenRevocationCacheService revocationCache;
    @Autowired SecurityEpochCacheService epochs;
    @Autowired MfaRecoveryCodeRepository recoveryCodes;
    @Autowired PasswordService passwords;
    @Autowired IdentityProperties properties;
    @Autowired TokenService tokens;
    @Autowired TransactionTemplate transactions;

    private User user;

    @BeforeEach
    void createAccount() {
        TenantContext.set(TENANT);
        if (!tenants.existsById(TENANT)) tenants.save(new Tenant(TENANT, "Authentication"));
        user = users.save(new User(TENANT, UUID.randomUUID() + "@test.local", "Login",
                passwords.hash(PASSWORD), Role.USER));
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private MockHttpServletRequest request() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr(CLIENT_ADDRESS);
        return request;
    }

    private Cookie login() {
        var response = new MockHttpServletResponse();
        var result = auth.login(new LoginRequest(user.getEmail(), PASSWORD), null, request(), response);
        assertThat(result.getBody()).isInstanceOf(LoginResponse.class);
        return response.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE);
    }

    private int refresh(Cookie cookie, MockHttpServletResponse response) {
        var request = request();
        request.setCookies(cookie);
        return auth.refresh(request, response).getStatusCode().value();
    }

    private User stored() {
        return users.findById(user.getId()).orElseThrow();
    }

    private void assertAudited(AuditAction... actions) {
        Awaitility.await().untilAsserted(() ->
                assertThat(audit.findByTenantIdOrderByCreatedAtDesc(TENANT, PageRequest.of(0, 50)))
                        .filteredOn(entry -> user.getId().equals(entry.getActorId()))
                        .filteredOn(entry -> CLIENT_ADDRESS.equals(entry.getSourceAddress()))
                        .extracting(AuditEntry::getAction)
                        .contains(actions));
    }

    @Test
    void passwordDenialsCommitAndSuccessfulLoginResetsTheCounter() {
        var wrong = new LoginRequest(user.getEmail(), "incorrect");
        assertThat(auth.login(wrong, null, request(), new MockHttpServletResponse()).getStatusCode().value())
                .isEqualTo(401);
        assertThat(stored().getFailedLoginAttempts()).isOne();
        login();
        assertThat(stored().getFailedLoginAttempts()).isZero();
        for (int n = 0; n < properties.lockoutThreshold(); n++) {
            assertThat(auth.login(wrong, null, request(), new MockHttpServletResponse()).getStatusCode().value())
                    .isEqualTo(401);
        }
        assertThat(stored().getLockedUntil()).isAfter(Instant.now());
        assertThat(stored().getLockoutLevel()).isOne();
        assertAudited(AuditAction.LOGIN_FAILED, AuditAction.LOGGED_IN, AuditAction.ACCOUNT_LOCKED);
    }

    @Test
    void rejectingStaleEpochRollsBackRotationAndBothRevocations() {
        var cookie = login();
        var claims = tokens.validate(cookie.getValue());
        var before = sessions.findById(claims.sessionId()).orElseThrow();
        transactions.executeWithoutResult(status -> users.incrementSecurityEpoch(user.getId()));
        var response = new MockHttpServletResponse();
        assertThatThrownBy(() -> refresh(cookie, response)).isInstanceOf(RefreshRejectedException.class);
        assertThat(response.getCookies()).isEmpty();
        var after = sessions.findById(claims.sessionId()).orElseThrow();
        assertThat(after.getRefreshTokenJti()).isEqualTo(before.getRefreshTokenJti());
        assertThat(after.getAccessTokenJti()).isEqualTo(before.getAccessTokenJti());
        assertThat(revocations.existsByJti(before.getRefreshTokenJti())).isFalse();
        assertThat(revocations.existsByJti(before.getAccessTokenJti())).isFalse();
    }

    @Test
    void rolledBackLogoutKeepsBothCredentialsAndTheSessionUsable() {
        var cookie = login();
        var claims = tokens.validate(cookie.getValue());
        var session = sessions.findById(claims.sessionId()).orElseThrow();
        String accessJti = session.getAccessTokenJti();
        String refreshJti = session.getRefreshTokenJti();

        transactions.executeWithoutResult(status -> {
            assertThat(sessionAuth.logout(claims.sessionId(), null, cookie.getValue(), CLIENT_ADDRESS))
                    .isEqualTo(SessionAuthenticationService.LogoutResult.CLEAR_COOKIE);
            sessions.flush();
            assertThat(sessions.existsById(claims.sessionId())).isFalse();
            assertThat(revocations.existsByJti(accessJti)).isTrue();
            assertThat(revocations.existsByJti(refreshJti)).isTrue();
            status.setRollbackOnly();
        });

        assertThat(sessions.existsById(claims.sessionId())).isTrue();
        for (String jti : List.of(accessJti, refreshJti)) {
            assertThat(revocations.existsByJti(jti)).isFalse();
            assertThat(revocationCache.isRevoked(jti)).isFalse();
        }
        assertThat(refresh(cookie, new MockHttpServletResponse())).isEqualTo(200);
    }

    @Test
    void concurrentRefreshCommitsOneRotationAndLogoutRevokesTheWinner() throws Exception {
        var cookie = login();
        var claims = tokens.validate(cookie.getValue());
        var barrier = new CyclicBarrier(2);
        var first = new MockHttpServletResponse();
        var second = new MockHttpServletResponse();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = List.of(first, second).stream().map(response -> workers.submit(() -> {
                TenantContext.set(TENANT);
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                    return refresh(cookie, response);
                } finally {
                    TenantContext.clear();
                }
            })).toList();
            assertThat(List.of(results.getFirst().get(15, TimeUnit.SECONDS),
                    results.getLast().get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 401);
        }
        assertThat(first.getCookies().length + second.getCookies().length).isOne();
        var winner = first.getCookies().length == 1 ? first : second;
        var rotated = winner.getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE);
        var fresh = tokens.validate(rotated.getValue());
        assertThat(fresh.sessionId()).isEqualTo(claims.sessionId());
        assertThat(sessions.findById(fresh.sessionId()).orElseThrow().getRefreshTokenJti()).isEqualTo(fresh.jti());
        assertThat(revocations.existsByJti(claims.jti())).isTrue();
        assertThat(refresh(cookie, new MockHttpServletResponse())).isEqualTo(401);
        var request = request();
        request.setCookies(rotated);
        assertThat(revocationCache.isRevoked(fresh.jti())).isFalse();
        assertThat(auth.logout(null, request, new MockHttpServletResponse()).getStatusCode().value()).isEqualTo(204);
        assertThat(sessions.existsById(fresh.sessionId())).isFalse();
        assertThat(revocations.existsByJti(fresh.jti())).isTrue();
        assertThat(revocationCache.isRevoked(fresh.jti())).isTrue();
        assertAudited(AuditAction.LOGGED_OUT);
    }

    @Test
    void enrollmentEvictsOnlyOnCommitAndRecoveryCodesAreSingleUse() throws Exception {
        var login = (LoginResponse) auth.login(new LoginRequest(user.getEmail(), PASSWORD),
                null, request(), new MockHttpServletResponse()).getBody();
        var claims = tokens.validate(login.accessToken());
        var request = request();
        request.setAttribute("tokenClaims", claims);
        var enrollment = mfa.enroll(request).getBody();
        assertThat(stored().getTotpSecret()).isNotNull();
        var code = new MfaVerifyRequest(currentCode(enrollment.secret()));
        long generation = epochs.evictionGeneration();
        transactions.executeWithoutResult(status -> {
            assertThat(mfa.verifyEnrollment(code, request).getStatusCode().value()).isEqualTo(200);
            assertThat(epochs.evictionGeneration()).isEqualTo(generation);
            status.setRollbackOnly();
        });
        assertThat(epochs.evictionGeneration()).isEqualTo(generation);
        assertThat(stored().isMfaEnabled()).isFalse();
        assertThat(stored().getSecurityEpoch()).isEqualTo(claims.securityEpoch());
        assertThat(sessions.existsById(claims.sessionId())).isTrue();
        assertThat(recoveryCodes.findAllByUserId(user.getId())).isEmpty();

        var codes = mfa.verifyEnrollment(code, request).getBody().recoveryCodes();
        assertThat(epochs.evictionGeneration()).isGreaterThan(generation);
        assertThat(stored().getSecurityEpoch()).isEqualTo(claims.securityEpoch() + 1);
        assertThat(stored().isMfaEnabled()).isTrue();
        assertThat(sessions.existsById(claims.sessionId())).isFalse();
        var challenge = (MfaChallengeResponse) auth.login(new LoginRequest(user.getEmail(), PASSWORD),
                null, request(), new MockHttpServletResponse()).getBody();
        var proof = new MfaLoginRequest(challenge.mfaPendingToken(), null, codes.getFirst(), true);
        var response = new MockHttpServletResponse();
        assertThat(auth.verifyMfa(proof, request(), response).getStatusCode().value()).isEqualTo(200);
        assertThat(response.getCookie(AuthCookieService.TRUSTED_DEVICE_COOKIE)).isNotNull();
        assertThat(recoveryCodes.findAllByUserId(user.getId())).hasSize(codes.size() - 1);
        assertThat(auth.verifyMfa(proof, request(), new MockHttpServletResponse()).getStatusCode().value())
                .isEqualTo(401);
        assertThat(stored().getFailedLoginAttempts()).isOne();
        var trusted = request();
        trusted.setCookies(response.getCookie(AuthCookieService.TRUSTED_DEVICE_COOKIE));
        var signedIn = auth.login(new LoginRequest(user.getEmail(), PASSWORD), null, trusted,
                new MockHttpServletResponse());
        assertThat(signedIn.getBody()).isInstanceOf(LoginResponse.class);
        assertThat(stored().getFailedLoginAttempts()).isZero();
        request.setAttribute("tokenClaims", tokens.validate(((LoginResponse) signedIn.getBody()).accessToken()));
        var replacement = mfa.regenerateRecoveryCodes(request).getBody().recoveryCodes();
        assertThat(replacement).hasSameSizeAs(codes).doesNotContainAnyElementsOf(codes);
        assertThat(recoveryCodes.findAllByUserId(user.getId())).hasSize(codes.size());
        assertAudited(AuditAction.MFA_ENROLLED, AuditAction.DEVICE_TRUSTED, AuditAction.RECOVERY_CODE_USED,
                AuditAction.MFA_VERIFY_FAILED, AuditAction.RECOVERY_CODES_REGENERATED);
    }

    @Test
    void failedSessionInsertCannotPublishACookieOrResetCounters() {
        user.setFailedLoginAttempts(1);
        users.save(user);
        var request = request();
        request.addHeader("User-Agent", "x".repeat(513));
        var response = new MockHttpServletResponse();
        assertThatThrownBy(() -> auth.login(new LoginRequest(user.getEmail(), PASSWORD),
                null, request, response)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(stored().getFailedLoginAttempts()).isOne();
        assertThat(sessions.countByUserIdAndTenantIdAndExpiresAtAfter(user.getId(), TENANT, Instant.now())).isZero();
        assertThat(response.getCookies()).isEmpty();
    }

    @Test
    void successfulMfaLoginPersistsTheConsumedTimeStep() throws Exception {
        var login = (LoginResponse) auth.login(new LoginRequest(user.getEmail(), PASSWORD),
                null, request(), new MockHttpServletResponse()).getBody();
        var request = request();
        request.setAttribute("tokenClaims", tokens.validate(login.accessToken()));
        var enrollment = mfa.enroll(request).getBody();
        var code = currentCode(enrollment.secret());
        assertThat(mfa.verifyEnrollment(new MfaVerifyRequest(code), request).getStatusCode().value()).isEqualTo(200);
        var challenge = (MfaChallengeResponse) auth.login(new LoginRequest(user.getEmail(), PASSWORD),
                null, request(), new MockHttpServletResponse()).getBody();
        var proof = new MfaLoginRequest(challenge.mfaPendingToken(), code, null, false);
        assertThat(auth.verifyMfa(proof, request(), new MockHttpServletResponse()).getStatusCode().value()).isEqualTo(200);
        Long consumed = stored().getLastUsedTotpStep();
        assertThat(consumed).isNotNull();
        var denied = new MockHttpServletResponse();
        assertThat(auth.verifyMfa(proof, request(), denied).getStatusCode().value()).isEqualTo(401);
        assertThat(denied.getCookies()).isEmpty();
        assertThat(stored().getLastUsedTotpStep()).isEqualTo(consumed);
        assertAudited(AuditAction.MFA_VERIFY_SUCCESS, AuditAction.MFA_VERIFY_FAILED);
    }

    private static String currentCode(String secret) throws Exception {
        var mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(TotpService.base32Decode(secret), "HmacSHA1"));
        byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(Instant.now().getEpochSecond() / 30).array());
        int value = ByteBuffer.wrap(hash).getInt(hash[hash.length - 1] & 15) & Integer.MAX_VALUE;
        return String.format(java.util.Locale.ROOT, "%06d", value % 1_000_000);
    }
}
