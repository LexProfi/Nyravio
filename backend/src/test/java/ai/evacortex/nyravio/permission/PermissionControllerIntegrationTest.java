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
package ai.evacortex.nyravio.permission;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.group.GroupMemberRepository;
import ai.evacortex.nyravio.group.GroupRepository;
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
class PermissionControllerIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private GroupRepository groupRepository;
    @Autowired private GroupMemberRepository memberRepository;
    @Autowired private PermissionGrantRepository grantRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private PermissionService permissionService;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private String adminToken;
    private String userToken;
    private User adminUser;
    private User regularUser;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        adminUser = new User("test-tenant", "admin@example.com", "SysAdmin",
                passwordService.hash("password123A"), Role.SYSTEM_ADMIN);
        userRepository.save(adminUser);

        regularUser = new User("test-tenant", "user@example.com", "User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(regularUser);

        adminToken = loginAndGetAccessToken("admin@example.com");
        userToken = loginAndGetAccessToken("user@example.com");
        permissionService.invalidateAll();
    }

    @AfterEach
    void tearDown() {
        grantRepository.deleteAll();
        memberRepository.deleteAll();
        groupRepository.deleteAll();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
        permissionService.invalidateAll();
    }

    @Test
    void adminCanGrantPermissionToUser() throws Exception {
        mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"USER\",\"granteeId\":\""
                                + regularUser.getId()
                                + "\",\"permission\":\"WRITE_MODELS\",\"grantType\":\"GRANT\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.granteeType").value("USER"))
                .andExpect(jsonPath("$.granteeId").value(regularUser.getId()))
                .andExpect(jsonPath("$.permission").value("WRITE_MODELS"))
                .andExpect(jsonPath("$.grantType").value("GRANT"));
    }

    @Test
    void adminCanGrantDenyToUser() throws Exception {
        mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"USER\",\"granteeId\":\""
                                + adminUser.getId()
                                + "\",\"permission\":\"DELETE_USERS\",\"grantType\":\"DENY\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.grantType").value("DENY"));
    }

    @Test
    void adminCanRevokeGrant() throws Exception {
        String grantId = createGrant(adminToken, "USER", regularUser.getId(),
                "MANAGE_INTEGRATIONS", "GRANT");

        mockMvc.perform(delete("/api/permissions/grants/" + grantId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void adminCanListGrantsForUser() throws Exception {
        createGrant(adminToken, "USER", regularUser.getId(), "WRITE_MODELS", "GRANT");
        createGrant(adminToken, "USER", regularUser.getId(), "MANAGE_INTEGRATIONS", "GRANT");

        mockMvc.perform(get("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("granteeType", "USER")
                        .param("granteeId", regularUser.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void adminCanGetEffectivePermissionsForUser() throws Exception {
        mockMvc.perform(get("/api/permissions/effective/" + regularUser.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(regularUser.getId()))
                .andExpect(jsonPath("$.permissions").isArray());
    }

    @Test
    void anyUserCanGetOwnEffectivePermissions() throws Exception {
        mockMvc.perform(get("/api/permissions/effective/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(regularUser.getId()))
                .andExpect(jsonPath("$.permissions[0]").value("READ_MODELS"));
    }

    @Test
    void regularUserCannotGrantPermissions() throws Exception {
        mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"USER\",\"granteeId\":\""
                                + regularUser.getId()
                                + "\",\"permission\":\"WRITE_MODELS\",\"grantType\":\"GRANT\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void regularUserCannotRevokeGrant() throws Exception {
        String grantId = createGrant(adminToken, "USER", regularUser.getId(),
                "WRITE_MODELS", "GRANT");

        mockMvc.perform(delete("/api/permissions/grants/" + grantId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void regularUserCannotViewOtherUserEffective() throws Exception {
        mockMvc.perform(get("/api/permissions/effective/" + adminUser.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void revokeNonexistentGrantReturns404() throws Exception {
        mockMvc.perform(delete("/api/permissions/grants/nonexistent")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void upsertChangesGrantTypeFromGrantToDeny() throws Exception {
        createGrant(adminToken, "USER", regularUser.getId(), "WRITE_MODELS", "GRANT");

        mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"USER\",\"granteeId\":\""
                                + regularUser.getId()
                                + "\",\"permission\":\"WRITE_MODELS\",\"grantType\":\"DENY\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.grantType").value("DENY"));

        mockMvc.perform(get("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("granteeType", "USER")
                        .param("granteeId", regularUser.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].grantType").value("DENY"));
    }

    @Test
    void adminCanGrantPermissionToGroup() throws Exception {
        String groupId = createGroup(adminToken, "TestGroup");

        mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"GROUP\",\"granteeId\":\""
                                + groupId
                                + "\",\"permission\":\"WRITE_MODELS\",\"grantType\":\"GRANT\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.granteeType").value("GROUP"))
                .andExpect(jsonPath("$.granteeId").value(groupId));
    }

    @Test
    void groupDenyRejectedAsBadRequest() throws Exception {
        String groupId = createGroup(adminToken, "DenyGroup");

        mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"GROUP\",\"granteeId\":\""
                                + groupId
                                + "\",\"permission\":\"WRITE_MODELS\",\"grantType\":\"DENY\"}"))
                .andExpect(status().isBadRequest());
    }

    private String loginAndGetAccessToken(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"password123A\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.get("accessToken").stringValue();
    }

    private String createGrant(String token, String granteeType, String granteeId,
                                String permission, String grantType) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"" + granteeType
                                + "\",\"granteeId\":\"" + granteeId
                                + "\",\"permission\":\"" + permission
                                + "\",\"grantType\":\"" + grantType + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.get("id").stringValue();
    }

    private String createGroup(String token, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.get("id").stringValue();
    }
}
