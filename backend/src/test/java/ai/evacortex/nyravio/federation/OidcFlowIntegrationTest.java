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

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
class OidcFlowIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private FederationProviderRepository providerRepository;
    @Autowired private SsoStateRepository stateRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();
    }

    @AfterEach
    void tearDown() {
        stateRepository.deleteAll();
        providerRepository.deleteAll();
    }

    @Test
    void authorizeReturns404ForMissingProvider() throws Exception {
        mockMvc.perform(get("/api/auth/sso/oidc/nonexistent/authorize")
                        .param("redirectUri", "http://localhost:3000/callback"))
                .andExpect(status().isNotFound());
    }

    @Test
    void authorizeReturns404ForDisabledProvider() throws Exception {
        FederationProvider provider = new FederationProvider("test-tenant", "Disabled", FederationProtocol.OIDC);
        provider.setEnabled(false);
        provider.setIssuerUrl("https://accounts.example.com");
        providerRepository.save(provider);

        mockMvc.perform(get("/api/auth/sso/oidc/" + provider.getId() + "/authorize")
                        .param("redirectUri", "http://localhost:3000/callback"))
                .andExpect(status().isNotFound());
    }

    @Test
    void callbackReturns400ForInvalidState() throws Exception {
        mockMvc.perform(post("/api/auth/sso/oidc/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"auth-code\",\"state\":\"invalid-state\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void callbackReturns400ForExpiredState() throws Exception {
        FederationProvider provider = new FederationProvider("test-tenant", "Test", FederationProtocol.OIDC);
        provider.setIssuerUrl("https://accounts.example.com");
        provider.setClientId("test-client");
        providerRepository.save(provider);

        SsoState expired = new SsoState("test-tenant", provider.getId(), FederationProtocol.OIDC,
                "verifier", "nonce", "http://localhost/callback",
                java.time.Instant.now().minusSeconds(600));
        stateRepository.save(expired);

        mockMvc.perform(post("/api/auth/sso/oidc/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"auth-code\",\"state\":\"" + expired.getId() + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void samlExchangeReturns400ForInvalidExchangeId() throws Exception {
        mockMvc.perform(post("/api/auth/sso/saml/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exchangeId\":\"invalid\"}"))
                .andExpect(status().isBadRequest());
    }
}
