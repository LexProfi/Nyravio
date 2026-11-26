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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
class SsoProvidersControllerIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private FederationProviderRepository providerRepository;
    @Autowired private AdminConfigRepository adminConfigRepository;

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
        providerRepository.deleteAll();
        adminConfigRepository.deleteAll();
    }

    @Test
    void returnsEmptyListWhenNoProviders() throws Exception {
        mockMvc.perform(get("/api/auth/sso/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void returnsEnabledOidcProviders() throws Exception {
        FederationProvider oidc = new FederationProvider("test-tenant", "Google", FederationProtocol.OIDC);
        oidc.setEnabled(true);
        providerRepository.save(oidc);

        mockMvc.perform(get("/api/auth/sso/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Google"))
                .andExpect(jsonPath("$[0].protocol").value("OIDC"));
    }

    @Test
    void excludesDisabledProviders() throws Exception {
        FederationProvider disabled = new FederationProvider("test-tenant", "Disabled", FederationProtocol.OIDC);
        disabled.setEnabled(false);
        providerRepository.save(disabled);

        mockMvc.perform(get("/api/auth/sso/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void excludesSamlProvidersWithoutEnterpriseFlag() throws Exception {
        FederationProvider saml = new FederationProvider("test-tenant", "Okta SAML", FederationProtocol.SAML);
        saml.setEnabled(true);
        providerRepository.save(saml);

        mockMvc.perform(get("/api/auth/sso/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void includesSamlProvidersWithEnterpriseFlag() throws Exception {
        AdminConfigEntry enterprise = new AdminConfigEntry("test-tenant",
                "identity.federation.enterprise.enabled");
        enterprise.setConfigValue("true");
        adminConfigRepository.save(enterprise);

        FederationProvider saml = new FederationProvider("test-tenant", "Okta SAML", FederationProtocol.SAML);
        saml.setEnabled(true);
        providerRepository.save(saml);

        mockMvc.perform(get("/api/auth/sso/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Okta SAML"))
                .andExpect(jsonPath("$[0].protocol").value("SAML"));
    }

    @Test
    void publicEndpointNoAuthRequired() throws Exception {
        mockMvc.perform(get("/api/auth/sso/providers"))
                .andExpect(status().isOk());
    }
}
