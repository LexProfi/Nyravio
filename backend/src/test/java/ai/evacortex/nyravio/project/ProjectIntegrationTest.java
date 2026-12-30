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
package ai.evacortex.nyravio.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class ProjectIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ProjectMemberRepository memberRepository;
    @Autowired private AuditRepository auditRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;

    private MockMvc mockMvc;
    private String ownerToken;
    private String memberToken;
    private String outsiderToken;
    private String adminToken;
    private String ownerId;
    private String memberId;
    private String outsiderId;

    private static final String TENANT = "test-tenant";
    private static final String PASSWORD = "password123A";

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User owner = new User(TENANT, "owner@example.com", "Owner",
                passwordService.hash(PASSWORD), Role.USER);
        userRepository.save(owner);
        ownerId = owner.getId();

        User member = new User(TENANT, "member@example.com", "Member",
                passwordService.hash(PASSWORD), Role.USER);
        userRepository.save(member);
        memberId = member.getId();

        User outsider = new User(TENANT, "outsider@example.com", "Outsider",
                passwordService.hash(PASSWORD), Role.USER);
        userRepository.save(outsider);
        outsiderId = outsider.getId();

        User admin = new User(TENANT, "admin@example.com", "Admin",
                passwordService.hash(PASSWORD), Role.SYSTEM_ADMIN);
        userRepository.save(admin);

        ownerToken = loginAndGetAccessToken("owner@example.com");
        memberToken = loginAndGetAccessToken("member@example.com");
        outsiderToken = loginAndGetAccessToken("outsider@example.com");
        adminToken = loginAndGetAccessToken("admin@example.com");
    }

    @AfterEach
    void tearDown() {
        auditRepository.deleteAll();
        memberRepository.deleteAll();
        projectRepository.deleteAll();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void createProjectReturns201WithFields() throws Exception {
        mockMvc.perform(post("/api/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Alpha","description":"First project"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.ownerId").value(ownerId))
                .andExpect(jsonPath("$.name").value("Alpha"))
                .andExpect(jsonPath("$.description").value("First project"))
                .andExpect(jsonPath("$.archived").value(false))
                .andExpect(jsonPath("$.memberCount").value(0));
    }

    @Test
    void createProjectWithoutNameReturns400() throws Exception {
        mockMvc.perform(post("/api/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"No name"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createProjectWithoutAuthReturns401() throws Exception {
        mockMvc.perform(post("/api/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Alpha"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void getProjectAsOwnerReturns200() throws Exception {
        String projectId = createProject(ownerToken, "Beta");

        mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Beta"));
    }

    @Test
    void getProjectAsMemberReturns200() throws Exception {
        String projectId = createProject(ownerToken, "Gamma");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Gamma"));
    }

    @Test
    void getProjectAsAdminReturns200() throws Exception {
        String projectId = createProject(ownerToken, "Delta");

        mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Delta"))
                .andExpect(jsonPath("$.managementOnly").value(true));
    }

    @Test
    void getProjectAsNonMemberReturns404() throws Exception {
        String projectId = createProject(ownerToken, "Epsilon");

        mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void getProjectNonexistentReturns404() throws Exception {
        mockMvc.perform(get("/api/projects/nonexistent-id")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void listProjectsReturnsOwnedAndMemberProjects() throws Exception {
        createProject(ownerToken, "Owned");
        String shared = createProject(ownerToken, "Shared");
        addMember(ownerToken, shared, memberId);
        createProject(ownerToken, "NotForMember");

        MvcResult result = mockMvc.perform(get("/api/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .param("page", "0").param("size", "50"))
                .andExpect(status().isOk())
                .andReturn();

        var json = objectMapper.readTree(result.getResponse().getContentAsString());
        var content = json.get("content");
        assertThat(content.size()).isEqualTo(1);
        assertThat(content.get(0).get("name").stringValue()).isEqualTo("Shared");
    }

    @Test
    void listProjectsExcludesArchivedProjects() throws Exception {
        createProject(ownerToken, "Active");
        String archived = createProject(ownerToken, "Archived");
        archiveProject(ownerToken, archived);

        MvcResult result = mockMvc.perform(get("/api/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .param("page", "0").param("size", "50"))
                .andExpect(status().isOk())
                .andReturn();

        var json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.get("content").size()).isEqualTo(1);
        assertThat(json.get("content").get(0).get("name").stringValue()).isEqualTo("Active");
    }

    @Test
    void updateProjectAsOwnerReturns200() throws Exception {
        String projectId = createProject(ownerToken, "Old Name");

        mockMvc.perform(patch("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"New Name","description":"Updated desc"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New Name"))
                .andExpect(jsonPath("$.description").value("Updated desc"));
    }

    @Test
    void updateProjectAsNonOwnerReturns404() throws Exception {
        String projectId = createProject(ownerToken, "Protected");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(patch("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Hijacked"}
                                """))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateProjectSettingsPreserved() throws Exception {
        String projectId = createProject(ownerToken, "Config");

        mockMvc.perform(patch("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"settings":"{\\"model\\":\\"gpt-4\\"}"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings").value("{\"model\":\"gpt-4\"}"));
    }

    @Test
    void updateProjectAsAdminReturns404() throws Exception {
        String projectId = createProject(ownerToken, "AdminCantEdit");

        mockMvc.perform(patch("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Hacked"}
                                """))
                .andExpect(status().isNotFound());
    }

    @Test
    void archiveProjectAsOwnerReturns200() throws Exception {
        String projectId = createProject(ownerToken, "ToArchive");

        mockMvc.perform(post("/api/projects/" + projectId + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));
    }

    @Test
    void archiveProjectAsAdminReturns404() throws Exception {
        String projectId = createProject(ownerToken, "AdminCantArchive");

        mockMvc.perform(post("/api/projects/" + projectId + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void archiveProjectAsNonOwnerReturns404() throws Exception {
        String projectId = createProject(ownerToken, "Secure");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(post("/api/projects/" + projectId + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void hardDeleteAsAdminReturns204() throws Exception {
        String projectId = createProject(ownerToken, "ToDelete");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(delete("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/projects/" + projectId + "/deletion-request")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deletionRequested").value(true));
        mockMvc.perform(delete("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void hardDeleteAsNonAdminReturns404() throws Exception {
        String projectId = createProject(ownerToken, "NotForYou");

        mockMvc.perform(delete("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void hardDeleteCascadesMembershipRecords() throws Exception {
        String projectId = createProject(ownerToken, "WithMembers");
        addMember(ownerToken, projectId, memberId);

        assertThat(memberRepository.countByProjectId(projectId)).isEqualTo(1);

        mockMvc.perform(delete("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/projects/" + projectId + "/deletion-request")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deletionRequested").value(true));
        mockMvc.perform(delete("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(memberRepository.countByProjectId(projectId)).isZero();
    }

    @Test
    void addMemberAsOwnerReturns201() throws Exception {
        String projectId = createProject(ownerToken, "TeamProject");

        mockMvc.perform(post("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + memberId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(memberId))
                .andExpect(jsonPath("$.roleLabel").value("member"));
    }

    @Test
    void addMemberAsNonOwnerReturns404() throws Exception {
        String projectId = createProject(ownerToken, "OnlyOwnerAdds");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(post("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + outsiderId + "\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void addOwnerAsMemberReturns400() throws Exception {
        String projectId = createProject(ownerToken, "OwnerAlready");

        mockMvc.perform(post("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + ownerId + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void addDuplicateMemberIdempotent() throws Exception {
        String projectId = createProject(ownerToken, "DupeTest");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(post("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + memberId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(memberId));

        assertThat(memberRepository.countByProjectId(projectId)).isEqualTo(1);
    }

    @Test
    void removeMemberAsOwnerReturns204() throws Exception {
        String projectId = createProject(ownerToken, "RemoveTest");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(delete("/api/projects/" + projectId + "/members/" + memberId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNoContent());

        assertThat(memberRepository.existsByProjectIdAndUserId(projectId, memberId)).isFalse();
    }

    @Test
    void memberCanRemoveSelf() throws Exception {
        String projectId = createProject(ownerToken, "SelfLeave");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(delete("/api/projects/" + projectId + "/members/" + memberId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isNoContent());

        assertThat(memberRepository.existsByProjectIdAndUserId(projectId, memberId)).isFalse();
    }

    @Test
    void cannotRemoveOwnerFromProject() throws Exception {
        String projectId = createProject(ownerToken, "OwnerStays");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(delete("/api/projects/" + projectId + "/members/" + ownerId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    void nonOwnerCannotRemoveOtherMember() throws Exception {
        String projectId = createProject(ownerToken, "NoRemove");
        addMember(ownerToken, projectId, memberId);
        addMember(ownerToken, projectId, outsiderId);

        mockMvc.perform(delete("/api/projects/" + projectId + "/members/" + outsiderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void listMembersAsOwnerReturns200() throws Exception {
        String projectId = createProject(ownerToken, "ListTest");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(get("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(memberId));
    }

    @Test
    void listMembersAsMemberReturns200() throws Exception {
        String projectId = createProject(ownerToken, "MemberView");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(get("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void listMembersAsNonMemberReturns404() throws Exception {
        String projectId = createProject(ownerToken, "Locked");

        mockMvc.perform(get("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void listMembersAsAdminReturns200() throws Exception {
        String projectId = createProject(ownerToken, "AdminView");
        addMember(ownerToken, projectId, memberId);

        mockMvc.perform(get("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void memberCountReflectsMembership() throws Exception {
        String projectId = createProject(ownerToken, "CountTest");
        addMember(ownerToken, projectId, memberId);
        addMember(ownerToken, projectId, outsiderId);

        mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberCount").value(2));
    }

    @Test
    void paginationCapPageSize() throws Exception {
        for (int i = 0; i < 3; i++) {
            createProject(ownerToken, "Page" + i);
        }

        MvcResult result = mockMvc.perform(get("/api/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .param("page", "0").param("size", "2"))
                .andExpect(status().isOk())
                .andReturn();

        var json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.get("content").size()).isEqualTo(2);
        assertThat(json.get("totalElements").asInt()).isEqualTo(3);
    }

    @Test
    void archiveIdempotentDoesNotChangeUpdatedAt() throws Exception {
        String projectId = createProject(ownerToken, "DoubleArchive");

        mockMvc.perform(post("/api/projects/" + projectId + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));

        MvcResult firstGet = mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        String updatedAt1 = objectMapper.readTree(
                firstGet.getResponse().getContentAsString()).get("updatedAt").stringValue();

        mockMvc.perform(post("/api/projects/" + projectId + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));

        MvcResult secondGet = mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        String updatedAt2 = objectMapper.readTree(
                secondGet.getResponse().getContentAsString()).get("updatedAt").stringValue();

        assertThat(updatedAt2).isEqualTo(updatedAt1);
    }

    @Test
    void settingsPersistedThroughReadCycle() throws Exception {
        String projectId = createProject(ownerToken, "SettingsTest");

        mockMvc.perform(patch("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"settings":"{\\"key\\":\\"val\\"}"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings").value("{\"key\":\"val\"}"));
    }

    private String loginAndGetAccessToken(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(
                result.getResponse().getContentAsString()).get("accessToken").stringValue();
    }

    private String createProject(String token, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(
                result.getResponse().getContentAsString()).get("id").stringValue();
    }

    private void addMember(String token, String projectId, String userId) throws Exception {
        mockMvc.perform(post("/api/projects/" + projectId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + userId + "\"}"))
                .andExpect(status().isCreated());
    }

    private void archiveProject(String token, String projectId) throws Exception {
        mockMvc.perform(post("/api/projects/" + projectId + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
    }
}
