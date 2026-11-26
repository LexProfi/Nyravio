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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
class PermissionEnforcementIntegrationTest {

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
    void userWithoutManageGroupsCannotCreateGroup() throws Exception {
        mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Blocked\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void userWithGroupGrantCanCreateGroup() throws Exception {
        grantPermissionViaAdmin("USER", regularUser.getId(), "MANAGE_GROUPS", "GRANT");
        permissionService.invalidateAll();

        mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Allowed\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void userWithGroupGrantCanUpdateGroup() throws Exception {
        String groupId = createGroupAsAdmin("ToUpdate");
        grantPermissionViaAdmin("USER", regularUser.getId(), "MANAGE_GROUPS", "GRANT");
        permissionService.invalidateAll();

        mockMvc.perform(put("/api/groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Updated\",\"description\":\"By user\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void userWithGroupGrantCanDeleteGroup() throws Exception {
        String groupId = createGroupAsAdmin("ToDelete");
        grantPermissionViaAdmin("USER", regularUser.getId(), "MANAGE_GROUPS", "GRANT");
        permissionService.invalidateAll();

        mockMvc.perform(delete("/api/groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void adminWithDenyCannotCreateGroup() throws Exception {
        grantPermissionViaAdmin("USER", adminUser.getId(), "MANAGE_GROUPS", "DENY");
        permissionService.invalidateAll();

        String freshAdminToken = loginAndGetAccessToken("admin@example.com");
        mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + freshAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Blocked\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void groupMembershipGrantsPermission() throws Exception {
        String groupId = createGroupAsAdmin("Writers");
        addMemberViaAdmin(groupId, regularUser.getId());
        grantPermissionViaAdmin("GROUP", groupId, "MANAGE_GROUPS", "GRANT");
        permissionService.invalidateAll();

        mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ByGroupMember\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void userDenyOverridesGroupGrantForEnforcement() throws Exception {
        String groupId = createGroupAsAdmin("EscalatedGroup");
        addMemberViaAdmin(groupId, regularUser.getId());
        grantPermissionViaAdmin("GROUP", groupId, "MANAGE_GROUPS", "GRANT");
        grantPermissionViaAdmin("USER", regularUser.getId(), "MANAGE_GROUPS", "DENY");
        permissionService.invalidateAll();

        mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ShouldFail\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminRoleCannotGrantPermissions() throws Exception {
        User adminRoleUser = new User("test-tenant", "roleadmin@example.com", "RoleAdmin",
                passwordService.hash("password123A"), Role.ADMIN);
        userRepository.save(adminRoleUser);
        String adminRoleToken = loginAndGetAccessToken("roleadmin@example.com");
        permissionService.invalidateAll();

        mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminRoleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"USER\",\"granteeId\":\""
                                + regularUser.getId()
                                + "\",\"permission\":\"WRITE_MODELS\",\"grantType\":\"GRANT\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticatedRequestsAreRejected() throws Exception {
        mockMvc.perform(post("/api/groups")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"NoAuth\"}"))
                .andExpect(status().isUnauthorized());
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

    private void grantPermissionViaAdmin(String granteeType, String granteeId,
                                          String permission, String grantType) throws Exception {
        mockMvc.perform(post("/api/permissions/grants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"granteeType\":\"" + granteeType
                                + "\",\"granteeId\":\"" + granteeId
                                + "\",\"permission\":\"" + permission
                                + "\",\"grantType\":\"" + grantType + "\"}"))
                .andExpect(status().isCreated());
    }

    private String createGroupAsAdmin(String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.get("id").stringValue();
    }

    private void addMemberViaAdmin(String groupId, String userId) throws Exception {
        mockMvc.perform(post("/api/groups/" + groupId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + userId + "\"}"))
                .andExpect(status().isCreated());
    }
}
