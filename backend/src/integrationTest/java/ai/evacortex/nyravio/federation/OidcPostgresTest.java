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

import ai.evacortex.nyravio.tenant.ActiveTenantResolver;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.AuthCookieService;
import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import ai.evacortex.nyravio.secret.SecretResolutionService;
import ai.evacortex.nyravio.tenant.TenantProperties;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OidcPostgresTest extends FederationPostgresSupport {
    private static final String ISSUER = "https://idp.example.test";
    private static final String CALLBACK = "/auth/sso/callback";
    private static final String DISCOVERY = """
            {"issuer":"https://idp.example.test","authorization_endpoint":"https://idp.example.test/authorize",
             "token_endpoint":"https://idp.example.test/token","jwks_uri":"https://idp.example.test/keys"}
            """;
    private static RSAKey key;

    @Autowired AuthCookieService cookies;
    @Autowired TenantProperties tenantProperties;
    @Autowired JitProvisioningService jit;
    @Autowired SessionService sessionService;
    @Autowired AuditService audit;
    @Autowired SecretResolutionService secrets;
    @Autowired FederationProperties properties;
    @Autowired IdentityProperties identity;
    @Autowired ObjectMapper mapper;
    @Autowired TransactionTemplate transactions;

    private FederationProvider provider;
    private OidcService oidc;
    private MockRestServiceServer server;

    @BeforeAll
    static void createSigningKey() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("test-idp").generate();
    }

    @BeforeEach
    void configureProvider() {
        provider = new FederationProvider(tenant, "OIDC", FederationProtocol.OIDC);
        provider.setIssuerUrl(ISSUER);
        provider.setClientId("workspace");
        provider.setClientSecretRef("plain:local-fixture");
        providers.save(provider);

        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        var transport = mock(SsrfSafeTransport.class);
        when(transport.newRestClient()).thenReturn(builder.build());
        var cache = new OidcMetadataCache(mapper, mock(OutboundEndpointValidator.class), transport, properties);
        oidc = new OidcService(providers, states, cache, jit, tokens, sessionService, audit, secrets,
                properties, identity, mapper, transactions, transport, csrf);
    }

    private void discovery(String document) {
        server.expect(requestTo(ISSUER + "/.well-known/openid-configuration"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(request -> assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse())
                .andRespond(withSuccess(document, MediaType.APPLICATION_JSON));
    }

    private SsoState authorize() throws Exception {
        var result = oidc.authorize(provider.getId(), tenant, CALLBACK);
        assertThat(result.authorizationUrl()).startsWith(ISSUER + "/authorize?");
        var state = states.findById(result.state()).orElseThrow();
        assertThat(state.getTenantId()).isEqualTo(tenant);
        assertThat(state.getProviderId()).isEqualTo(provider.getId());
        assertThat(state.getNonce()).isNotBlank();
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(state.getCodeVerifier().getBytes(StandardCharsets.US_ASCII)));
        assertThat(query(result.authorizationUrl()))
                .containsEntry("state", state.getId()).containsEntry("nonce", state.getNonce())
                .containsEntry("client_id", "workspace").containsEntry("response_type", "code")
                .containsEntry("scope", "openid email profile").containsEntry("redirect_uri", CALLBACK)
                .containsEntry("code_challenge_method", "S256").containsEntry("code_challenge", challenge);
        server.verify();
        server.reset();
        return state;
    }

    private JWTClaimsSet.Builder claims(SsoState state) {
        return new JWTClaimsSet.Builder().issuer(ISSUER).subject("subject").audience("workspace")
                .expirationTime(Date.from(Instant.now().plusSeconds(600))).claim("nonce", state.getNonce())
                .claim("email", EMAIL).claim("email_verified", true).claim("name", "Alex").claim("sid", "oidc-session");
    }

    private void exchange(SsoState state, JWTClaimsSet.Builder claims) throws Exception {
        expectToken(state, claims, key);
        server.expect(requestTo(ISSUER + "/keys")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"keys\":[" + key.toPublicJWK() + "]}", MediaType.APPLICATION_JSON));
    }

    private void expectToken(SsoState state, JWTClaimsSet.Builder claims, RSAKey signer) throws Exception {
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                claims.build());
        jwt.sign(new RSASSASigner(signer));
        var response = mapper.writeValueAsString(Map.of("id_token", jwt.serialize()));
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "authorization_code");
        form.add("code", "local-code");
        form.add("redirect_uri", CALLBACK);
        form.add("client_id", "workspace");
        form.add("client_secret", "local-fixture");
        form.add("code_verifier", state.getCodeVerifier());
        server.expect(requestTo(ISSUER + "/token")).andExpect(method(HttpMethod.POST))
                .andExpect(content().formData(form))
                .andExpect(request -> assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse())
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }

    @Test
    void cachedKeysVerifyEachNewTokenIndependently() throws Exception {
        discovery(DISCOVERY);
        var first = authorize();
        exchange(first, claims(first).claim("email_verified", false));
        assertThatThrownBy(() -> oidc.callback("local-code", first.getId(), ADDRESS))
                .isInstanceOf(SsoAuthenticationException.class).hasMessageContaining("not verified");
        server.verify();
        server.reset();

        var second = authorize();
        // Only the token endpoint should be contacted while the issuer's key set is cached.
        expectToken(second, claims(second), new RSAKeyGenerator(2048).generate());
        assertThatThrownBy(() -> oidc.callback("local-code", second.getId(), ADDRESS))
                .isInstanceOf(SsoAuthenticationException.class).hasMessageContaining("validation failed");
        server.verify();
        assertThat(users.findByTenantIdAndEmail(tenant, EMAIL)).isEmpty();
        assertNoLogin();
    }

    @Test
    void cachedDiscoveryAndSignedCodeExchangeProvisionOnlyTheSelectedTenant() throws Exception {
        var other = existingUser(otherTenant);
        discovery(DISCOVERY);
        var first = authorize();
        var state = authorize();
        assertThat(state.getNonce()).isNotEqualTo(first.getNonce());
        assertThat(state.getCodeVerifier()).isNotEqualTo(first.getCodeVerifier());
        exchange(state, claims(state));
        var controller = new OidcController(oidc, cookies, new ActiveTenantResolver(tenantProperties, tenants));
        var response = new MockHttpServletResponse();
        var login = controller.callback(new OidcCallbackRequest("local-code", state.getId()),
                new MockHttpServletRequest(), response).getBody();
        var user = users.findByTenantIdAndEmail(tenant, EMAIL).orElseThrow();
        assertThat(user.getRole()).isEqualTo(Role.USER);
        assertThat(user.getDisplayName()).isEqualTo("Alex");
        assertThat(users.findById(other.getId()).orElseThrow().getDisplayName()).isEqualTo("Local name");
        assertThat(states.existsById(state.getId())).isFalse();
        assertThat(states.existsById(first.getId())).isTrue();
        assertThatThrownBy(() -> oidc.callback("local-code", state.getId(), ADDRESS))
                .isInstanceOf(InvalidSsoStateException.class);
        server.verify();
        assertCookieLogin(login, response, user, FederationProtocol.OIDC);
    }

    @ParameterizedTest
    @ValueSource(strings = {"issuer", "audience", "expiry", "nonce", "email", "verification"})
    void rejectsInvalidClaimsBeforeCreatingAccountOrSession(String invalid) throws Exception {
        discovery(DISCOVERY);
        var state = authorize();
        var claims = claims(state);
        switch (invalid) {
            case "issuer" -> claims.issuer("https://other.example.test");
            case "audience" -> claims.audience("another-client");
            case "expiry" -> claims.expirationTime(Date.from(Instant.now().minusSeconds(600)));
            case "nonce" -> claims.claim("nonce", "other");
            case "email" -> claims.claim("email", "");
            case "verification" -> claims.claim("email_verified", false);
            default -> throw new AssertionError(invalid);
        }
        exchange(state, claims);
        assertThatThrownBy(() -> oidc.callback("local-code", state.getId(), ADDRESS))
                .isInstanceOf(SsoAuthenticationException.class);
        server.verify();
        assertThat(users.findByTenantIdAndEmail(tenant, EMAIL)).isEmpty();
        assertNoLogin();
    }

    @Test
    void jitRejectionRollsBackStateConsumption() throws Exception {
        provider.setJitProvisioning(false);
        providers.save(provider);
        discovery(DISCOVERY);
        var state = authorize();
        exchange(state, claims(state));
        assertThatThrownBy(() -> oidc.callback("local-code", state.getId(), ADDRESS))
                .isInstanceOf(SsoAuthenticationException.class).hasMessageContaining("JIT");
        server.verify();
        assertThat(states.existsById(state.getId())).isTrue();
        assertThat(users.findByTenantIdAndEmail(tenant, EMAIL)).isEmpty();
        assertNoLogin();
    }

    @Test
    void disabledLocalAccountCannotCreateSessionWithValidClaims() throws Exception {
        var user = existingUser(tenant);
        user.setEnabled(false);
        users.save(user);
        discovery(DISCOVERY);
        var state = authorize();
        exchange(state, claims(state));
        assertThatThrownBy(() -> oidc.callback("local-code", state.getId(), ADDRESS))
                .isInstanceOf(SsoAuthenticationException.class).hasMessageContaining("disabled");
        server.verify();
        assertThat(users.findById(user.getId()).orElseThrow().getDisplayName()).isEqualTo("Local name");
        assertThat(states.existsById(state.getId())).isTrue();
        assertNoLogin();
    }

    @Test
    void rejectsDisabledProviderBeforeSendingCode() throws Exception {
        discovery(DISCOVERY);
        var state = authorize();
        provider.setEnabled(false);
        providers.save(provider);
        assertThatThrownBy(() -> oidc.callback("local-code", state.getId(), ADDRESS))
                .isInstanceOf(FederationProviderNotFoundException.class);
        server.verify();
        assertNoLogin();
    }

    @Test
    void rejectsProviderFromAnotherTenantAndNonLocalRedirectBeforeDiscovery() {
        assertThatThrownBy(() -> oidc.authorize(provider.getId(), otherTenant, CALLBACK))
                .isInstanceOf(FederationProviderNotFoundException.class);
        assertThatThrownBy(() -> oidc.authorize(provider.getId(), tenant, "https://other.example.test/callback"))
                .isInstanceOf(IllegalArgumentException.class);
        assertNoLogin();
    }

    @Test
    void incompleteDiscoveryCannotStartLogin() {
        discovery("{\"issuer\":\"https://idp.example.test\"}");
        assertThatThrownBy(() -> oidc.authorize(provider.getId(), tenant, CALLBACK))
                .isInstanceOf(SsoAuthenticationException.class);
        server.verify();
        assertNoLogin();
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 400, 503})
    void unsuccessfulDiscoveryStatusRejectsEvenValidMetadata(int status) {
        server.expect(requestTo(ISSUER + "/.well-known/openid-configuration"))
                .andRespond(withStatus(HttpStatus.valueOf(status)).body(DISCOVERY)
                        .contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> oidc.authorize(provider.getId(), tenant, CALLBACK))
                .isInstanceOf(SsoAuthenticationException.class);
        server.verify();
        assertNoLogin();
    }

    @Test
    void discoveryAcceptsExactlyTheByteLimitAndRejectsOneExtraByte() throws Exception {
        String atLimit = DISCOVERY + " ".repeat(524_288 - DISCOVERY.getBytes(StandardCharsets.UTF_8).length);
        discovery(atLimit + " ");
        discovery(atLimit);
        assertThatThrownBy(() -> oidc.authorize(provider.getId(), tenant, CALLBACK))
                .isInstanceOf(SsoAuthenticationException.class);
        authorize();
        server.verify();
        assertNoLogin();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "{\"error\":\"invalid_grant\"}"})
    void tokenEndpointErrorStopsBeforeFetchingKeys(String body) throws Exception {
        discovery(DISCOVERY);
        var state = authorize();
        server.expect(requestTo(ISSUER + "/token"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> oidc.callback("local-code", state.getId(), ADDRESS))
                .isInstanceOf(SsoAuthenticationException.class);
        server.verify();
        assertThat(users.findByTenantIdAndEmail(tenant, EMAIL)).isEmpty();
        assertNoLogin();
    }

    @Test
    void oversizedJwksCannotValidateAnOtherwiseValidToken() throws Exception {
        discovery(DISCOVERY);
        var state = authorize();
        expectToken(state, claims(state), key);
        server.expect(requestTo(ISSUER + "/keys"))
                .andRespond(withSuccess("{\"keys\":[" + key.toPublicJWK() + "]}" + " ".repeat(524_288),
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> oidc.callback("local-code", state.getId(), ADDRESS))
                .isInstanceOf(SsoAuthenticationException.class);
        server.verify();
        assertThat(users.findByTenantIdAndEmail(tenant, EMAIL)).isEmpty();
        assertNoLogin();
    }
}
