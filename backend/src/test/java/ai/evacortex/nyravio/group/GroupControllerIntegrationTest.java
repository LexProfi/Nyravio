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
package ai.evacortex.nyravio.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.permission.PermissionGrantRepository;
import ai.evacortex.nyravio.permission.PermissionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class GroupControllerIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private GroupRepository groupRepository;
    @Autowired private GroupMemberRepository memberRepository;
    @Autowired private PermissionGrantRepository permissionGrantRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private PermissionService permissionService;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private String adminToken;
    private String userToken;
    private String regularUserId;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User admin = new User("test-tenant", "admin@example.com", "Admin",
                passwordService.hash("password123A"), Role.ADMIN);
        userRepository.save(admin);

        User regularUser = new User("test-tenant", "user@example.com", "User",
                passwordService.hash("password123A"), Role.USER);
        userRepository.save(regularUser);
        regularUserId = regularUser.getId();

        adminToken = loginAndGetAccessToken("admin@example.com");
        userToken = loginAndGetAccessToken("user@example.com");
        permissionService.invalidateAll();
    }

    @AfterEach
    void tearDown() {
        permissionGrantRepository.deleteAll();
        memberRepository.deleteAll();
        groupRepository.deleteAll();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
        permissionService.invalidateAll();
    }

    @Test
    void adminCanCreateGroup() throws Exception {
        mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Engineering\",\"description\":\"Dev team\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name").value("Engineering"))
                .andExpect(jsonPath("$.description").value("Dev team"))
                .andExpect(jsonPath("$.memberCount").value(0));
    }

    @Test
    void adminCanListGroups() throws Exception {
        createGroup(adminToken, "Group1");
        createGroup(adminToken, "Group2");

        mockMvc.perform(get("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void adminCanGetGroupById() throws Exception {
        String groupId = createGroup(adminToken, "TestGroup");

        mockMvc.perform(get("/api/groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("TestGroup"));
    }

    @Test
    void adminCanUpdateGroup() throws Exception {
        String groupId = createGroup(adminToken, "Original");

        mockMvc.perform(put("/api/groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Updated\",\"description\":\"New desc\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Updated"))
                .andExpect(jsonPath("$.description").value("New desc"));
    }

    @Test
    void adminCanDeleteGroup() throws Exception {
        String groupId = createGroup(adminToken, "ToDelete");

        mockMvc.perform(delete("/api/groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(groupRepository.findById(groupId)).isEmpty();
    }

    @Test
    void adminCanAddAndListMembers() throws Exception {
        String groupId = createGroup(adminToken, "TeamGroup");

        mockMvc.perform(post("/api/groups/" + groupId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + regularUserId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(regularUserId));

        mockMvc.perform(get("/api/groups/" + groupId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(regularUserId));
    }

    @Test
    void adminCanRemoveMember() throws Exception {
        String groupId = createGroup(adminToken, "TeamGroup");
        addMember(adminToken, groupId, regularUserId);

        mockMvc.perform(delete("/api/groups/" + groupId + "/members/" + regularUserId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(memberRepository.findByGroupIdAndUserId(groupId, regularUserId)).isEmpty();
    }

    @Test
    void regularUserCanListGroupsButNotCreate() throws Exception {
        createGroup(adminToken, "Visible");

        mockMvc.perform(get("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Attempt\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void duplicateGroupNameRejected() throws Exception {
        createGroup(adminToken, "Unique");

        mockMvc.perform(post("/api/groups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Unique\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void renameToExistingNameRejected() throws Exception {
        createGroup(adminToken, "First");
        String secondId = createGroup(adminToken, "Second");

        mockMvc.perform(put("/api/groups/" + secondId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"First\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void addDuplicateMemberRejected() throws Exception {
        String groupId = createGroup(adminToken, "Team");
        addMember(adminToken, groupId, regularUserId);

        mockMvc.perform(post("/api/groups/" + groupId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + regularUserId + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void groupNotFoundReturns404() throws Exception {
        mockMvc.perform(get("/api/groups/nonexistent")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteGroupCascadesMembers() throws Exception {
        String groupId = createGroup(adminToken, "CascadeTest");
        addMember(adminToken, groupId, regularUserId);

        mockMvc.perform(delete("/api/groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(memberRepository.findAllByGroupId(groupId, PageRequest.of(0, 500))).isEmpty();
    }

    @Test
    void memberCountReflectsAdditions() throws Exception {
        String groupId = createGroup(adminToken, "CountTest");
        addMember(adminToken, groupId, regularUserId);

        mockMvc.perform(get("/api/groups/" + groupId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberCount").value(1));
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

    private void addMember(String token, String groupId, String userId) throws Exception {
        mockMvc.perform(post("/api/groups/" + groupId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + userId + "\"}"))
                .andExpect(status().isCreated());
    }
}
