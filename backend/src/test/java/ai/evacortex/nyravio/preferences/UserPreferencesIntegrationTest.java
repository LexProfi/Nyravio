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
package ai.evacortex.nyravio.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.audit.AuditRepository;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class UserPreferencesIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private UserPreferencesRepository preferencesRepository;
    @Autowired private AuditRepository auditRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;

    private MockMvc mockMvc;
    private String userToken;
    private String adminToken;
    private User regularUser;

    private static final String TENANT = "test-tenant";
    private static final String PASSWORD = "password123A";

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        regularUser = new User(TENANT, "prefs-user@example.com", "PrefsUser",
                passwordService.hash(PASSWORD), Role.USER);
        userRepository.save(regularUser);

        User admin = new User(TENANT, "prefs-admin@example.com", "PrefsAdmin",
                passwordService.hash(PASSWORD), Role.ADMIN);
        userRepository.save(admin);

        userToken = loginAndGetAccessToken("prefs-user@example.com");
        adminToken = loginAndGetAccessToken("prefs-admin@example.com");
    }

    @AfterEach
    void tearDown() {
        auditRepository.deleteAll();
        preferencesRepository.deleteAllInBatch();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void getReturnsEmptyPreferencesWhenNoneSet() throws Exception {
        mockMvc.perform(get("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customInstructions").doesNotExist())
                .andExpect(jsonPath("$.verbosity").doesNotExist())
                .andExpect(jsonPath("$.maxCustomInstructionsLength").value(2000));
    }

    @Test
    void putCreatesPreferences() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":"Be concise","verbosity":"CONCISE"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customInstructions").value("Be concise"))
                .andExpect(jsonPath("$.verbosity").value("CONCISE"))
                .andExpect(jsonPath("$.updatedAt").exists());
    }

    @Test
    void putDeepMergesFields() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":"Original","verbosity":"DETAILED"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"formality":"FORMAL"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customInstructions").value("Original"))
                .andExpect(jsonPath("$.verbosity").value("DETAILED"))
                .andExpect(jsonPath("$.formality").value("FORMAL"));
    }

    @Test
    void putClearsFieldWhenSetToNull() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":"First"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":null}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customInstructions").doesNotExist());
    }

    @Test
    void putRejectsCustomInstructionsTooLong() throws Exception {
        String tooLong = "x".repeat(2001);
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customInstructions\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void putAcceptsMaxLengthInstructions() throws Exception {
        String exact = "x".repeat(2000);
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customInstructions\":\"" + exact + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void putRejectsInvalidLanguageTag() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"preferredResponseLanguage":"not valid!!"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void putAcceptsValidLanguageTag() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"preferredResponseLanguage":"en-GB"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredResponseLanguage").value("en-GB"));
    }

    @Test
    void putSetsAllFieldsAtOnce() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "customInstructions":"All fields",
                                  "verbosity":"DETAILED",
                                  "formality":"CASUAL",
                                  "codeStyle":"VERBOSE",
                                  "preferredResponseLanguage":"ja"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customInstructions").value("All fields"))
                .andExpect(jsonPath("$.verbosity").value("DETAILED"))
                .andExpect(jsonPath("$.formality").value("CASUAL"))
                .andExpect(jsonPath("$.codeStyle").value("VERBOSE"))
                .andExpect(jsonPath("$.preferredResponseLanguage").value("ja"));
    }

    @Test
    void putSetsChatPreferences() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sendBehavior":"MODIFIER_SENDS",
                                  "messageFontSize":"LARGE",
                                  "codeBlockTheme":"DARK",
                                  "autoTitleEnabled":true,
                                  "autoScrollEnabled":false,
                                  "notificationSound":true,
                                  "thinkingBlockDefault":"ALWAYS_EXPANDED"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sendBehavior").value("MODIFIER_SENDS"))
                .andExpect(jsonPath("$.messageFontSize").value("LARGE"))
                .andExpect(jsonPath("$.codeBlockTheme").value("DARK"))
                .andExpect(jsonPath("$.autoTitleEnabled").value(true))
                .andExpect(jsonPath("$.autoScrollEnabled").value(false))
                .andExpect(jsonPath("$.notificationSound").value(true))
                .andExpect(jsonPath("$.thinkingBlockDefault").value("ALWAYS_EXPANDED"));
    }

    @Test
    void putDeepMergesChatPreferencesWithExisting() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":"Keep","sendBehavior":"ENTER_SENDS"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"messageFontSize":"SMALL","notificationSound":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customInstructions").value("Keep"))
                .andExpect(jsonPath("$.sendBehavior").value("ENTER_SENDS"))
                .andExpect(jsonPath("$.messageFontSize").value("SMALL"))
                .andExpect(jsonPath("$.notificationSound").value(false));
    }

    @Test
    void putRejectsInvalidSendBehavior() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sendBehavior":"INVALID"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void putClearsChatPreferencesWhenNull() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sendBehavior":"ENTER_SENDS","notificationSound":true}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sendBehavior":null,"notificationSound":null}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sendBehavior").doesNotExist())
                .andExpect(jsonPath("$.notificationSound").doesNotExist());
    }

    @Test
    void deleteResetsPreferences() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":"Will be deleted"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customInstructions").doesNotExist());
    }

    @Test
    void deleteIsIdempotent() throws Exception {
        mockMvc.perform(delete("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void getReturns401WithoutAuth() throws Exception {
        mockMvc.perform(get("/api/preferences"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void putReturns401WithoutAuth() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":"test"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminCanReadCustomInstructions() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":"Admin should see this"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/users/" + regularUser.getId() + "/custom-instructions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(regularUser.getId()))
                .andExpect(jsonPath("$.customInstructions").value("Admin should see this"));
    }

    @Test
    void adminReturns404WhenNoPreferences() throws Exception {
        mockMvc.perform(get("/api/admin/users/" + regularUser.getId() + "/custom-instructions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminReturns404ForNonexistentUser() throws Exception {
        mockMvc.perform(get("/api/admin/users/nonexistent-id/custom-instructions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void regularUserCannotAccessAdminEndpoint() throws Exception {
        mockMvc.perform(get("/api/admin/users/" + regularUser.getId() + "/custom-instructions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void preferencesIsolatedBetweenUsers() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customInstructions":"User's private instructions"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customInstructions").doesNotExist());
    }

    @Test
    void putRejectsInvalidEnumValue() throws Exception {
        mockMvc.perform(put("/api/preferences")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"verbosity":"INVALID_VALUE"}
                                """))
                .andExpect(status().isBadRequest());
    }

    private String loginAndGetAccessToken(String email) throws Exception {
        MvcResult result = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("accessToken").asString();
    }
}
