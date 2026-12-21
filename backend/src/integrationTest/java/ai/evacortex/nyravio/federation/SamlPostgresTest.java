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
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.identity.LoginResponse;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.saml2.core.OpenSamlInitializationService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SamlPostgresTest extends FederationPostgresSupport {
    private static SamlResponseFixture idp;
    private static SamlResponseFixture previousIdp;

    @Autowired SamlController controller;
    @Autowired SamlService saml;
    @Autowired AdminConfigRepository config;
    private FederationProvider provider;

    @BeforeAll
    static void createSigningKeys() throws Exception {
        // These service-level tests require a populated OpenSAML registry.
        // Application bootstrap is outside this fixture.
        OpenSamlInitializationService.initialize();
        idp = new SamlResponseFixture();
        previousIdp = new SamlResponseFixture();
    }

    @BeforeEach
    void configureProvider() {
        enableEnterprise(tenant);
        provider = new FederationProvider(tenant, "SAML", FederationProtocol.SAML);
        provider.setIdpEntityId("https://idp.example.test");
        provider.setIdpSsoUrl("https://idp.example.test/login");
        provider.setSpEntityId("workspace");
        provider.setDisplayNameAttribute("display");
        provider.setIdpCertificates(idp.certificate);
        providers.save(provider);
    }

    private void enableEnterprise(String tenantId) {
        var gate = new AdminConfigEntry(tenantId, "identity.federation.enterprise.enabled");
        gate.setConfigValue("true");
        gate.setUpdatedAt(Instant.now());
        config.save(gate);
    }

    private SsoState startLogin() throws Exception {
        String redirect = saml.initiateLogin(provider.getId(), tenant).redirectUrl();
        assertThat(redirect).startsWith(provider.getIdpSsoUrl() + "?");
        var params = query(redirect);
        var state = states.findById(params.get("RelayState")).orElseThrow();
        assertThat(state.getTenantId()).isEqualTo(tenant);
        assertThat(state.getProviderId()).isEqualTo(provider.getId());
        assertThat(state.getAuthnRequestId()).isNotBlank();
        byte[] compressed = Base64.getDecoder().decode(params.get("SAMLRequest"));
        var inflater = new Inflater(true);
        try (var stream = new InflaterInputStream(new ByteArrayInputStream(compressed), inflater)) {
            assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                    .contains("ID=\"" + state.getAuthnRequestId() + "\"", "<saml:Issuer>workspace</saml:Issuer>",
                            "Destination=\"" + provider.getIdpSsoUrl() + "\"");
        } finally {
            inflater.end();
        }
        return state;
    }

    private String accept(SsoState state) throws Exception {
        var future = Instant.now().plusSeconds(600);
        String response = idp.response(state.getAuthnRequestId(), future, future);
        String location = saml.processAcsResponse(response, state.getId(), ADDRESS);
        assertNoLogin();
        return query(location).get("ssoExchange");
    }

    @Test
    void signedResponseMatchesLocalAccountAndOnlyExchangeIssuesCredentials() throws Exception {
        var local = existingUser(tenant);
        provider.setIdpCertificates(previousIdp.certificate + "\n" + idp.certificate);
        providers.save(provider);
        var state = startLogin();
        String exchange = accept(state);
        var claimed = states.findById(exchange).orElseThrow();
        assertThat(claimed.getUserId()).isEqualTo(local.getId());
        assertThat(claimed.getNonce()).isEqualTo("idp-session");
        assertThatThrownBy(() -> accept(state)).isInstanceOf(InvalidSsoStateException.class);
        var matched = users.findById(local.getId()).orElseThrow();
        assertThat(matched.getDisplayName()).isEqualTo("Alex");
        assertThat(matched.getPasswordHash()).isEqualTo(local.getPasswordHash());
        assertThat(matched.getRole()).isEqualTo(local.getRole());
        var response = new MockHttpServletResponse();
        var login = controller.exchange(new SsoExchangeRequest(exchange),
                new MockHttpServletRequest(), response).getBody();
        assertThat(states.existsById(exchange)).isFalse();
        assertThatThrownBy(() -> saml.exchange(exchange, ADDRESS)).isInstanceOf(InvalidSsoStateException.class);
        assertCookieLogin(login, response, matched, FederationProtocol.SAML);
    }

    @Test
    void competingExchangesCommitOnlyOneSession() throws Exception {
        String exchange = accept(startLogin());
        var start = new CyclicBarrier(2);
        Callable<Optional<LoginResponse>> attempt = () -> {
            TenantContext.set(tenant);
            try {
                start.await(10, TimeUnit.SECONDS);
                return Optional.of(saml.exchange(exchange, ADDRESS));
            } catch (InvalidSsoStateException consumed) {
                return Optional.empty();
            } finally {
                TenantContext.clear();
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = pool.invokeAll(List.of(attempt, attempt), 30, TimeUnit.SECONDS);
            var successes = List.of(attempts.getFirst().get(), attempts.getLast().get())
                    .stream().flatMap(Optional::stream).toList();
            assertThat(successes).hasSize(1);
            var login = successes.getFirst();
            assertThat(states.existsById(exchange)).isFalse();
            assertLogin(login, login.refreshToken(), users.findByTenantIdAndEmail(tenant, EMAIL).orElseThrow(),
                    FederationProtocol.SAML);
        }
    }

    @Test
    void disabledAccountRollsBackExchangeConsumption() throws Exception {
        String exchange = accept(startLogin());
        var user = users.findByTenantIdAndEmail(tenant, EMAIL).orElseThrow();
        user.setEnabled(false);
        users.save(user);
        assertThatThrownBy(() -> saml.exchange(exchange, ADDRESS)).isInstanceOf(SsoAuthenticationException.class);
        assertThat(states.existsById(exchange)).isTrue();
        assertNoLogin();
    }

    @Test
    void enterpriseGateAndProviderLookupAreTenantScoped() {
        assertThatThrownBy(() -> saml.initiateLogin(provider.getId(), otherTenant))
                .isInstanceOf(FederationEnterpriseGateException.class);
        enableEnterprise(otherTenant);
        assertThatThrownBy(() -> saml.initiateLogin(provider.getId(), otherTenant))
                .isInstanceOf(FederationProviderNotFoundException.class);
        assertNoLogin();
    }

    @Test
    void rejectsUnclaimedExpiredAndUnknownRelayState() throws Exception {
        var pending = startLogin();
        assertThatThrownBy(() -> saml.exchange(pending.getId(), ADDRESS))
                .isInstanceOf(InvalidSsoStateException.class);
        var expired = states.save(new SsoState(tenant, provider.getId(), FederationProtocol.SAML,
                Instant.now().minusSeconds(600)));
        for (String id : List.of(expired.getId(), "unknown")) {
            assertThatThrownBy(() -> saml.processAcsResponse("unused", id, ADDRESS))
                    .isInstanceOf(InvalidSsoStateException.class);
        }
        assertNoLogin();
    }

    @Test
    void rejectsUnrelatedResponseUntrustedSignerAndExpiredAssertionsBeforeProvisioning() throws Exception {
        var state = startLogin();
        String request = state.getAuthnRequestId();
        var future = Instant.now().plusSeconds(600);
        var past = Instant.now().minusSeconds(600);
        reject(state, idp.response("_different", future, future), "InResponseTo");
        reject(state, previousIdp.response(request, future, future), "signature");
        reject(state, idp.response(request, past, future), "Conditions");
        reject(state, idp.response(request, future, past), "SubjectConfirmationData");
        assertThat(users.findByTenantIdAndEmail(tenant, EMAIL)).isEmpty();
        assertThat(states.findById(state.getId()).orElseThrow().getUserId()).isNull();
        assertNoLogin();
    }

    private void reject(SsoState state, String response, String reason) {
        assertThatThrownBy(() -> saml.processAcsResponse(response, state.getId(), ADDRESS))
                .isInstanceOf(SsoAuthenticationException.class).hasMessageContaining(reason);
    }
}
