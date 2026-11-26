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
package ai.evacortex.nyravio.folder;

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
class FolderIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private FolderRepository folderRepository;
    @Autowired private AuditRepository auditRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository revocationRepository;

    private MockMvc mockMvc;
    private String ownerToken;
    private String outsiderToken;

    private static final String TENANT = "test-tenant";
    private static final String PASSWORD = "password123A";

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User owner = new User(TENANT, "folder-owner@example.com", "FolderOwner",
                passwordService.hash(PASSWORD), Role.USER);
        userRepository.save(owner);

        User outsider = new User(TENANT, "folder-outsider@example.com", "FolderOutsider",
                passwordService.hash(PASSWORD), Role.USER);
        userRepository.save(outsider);

        ownerToken = loginAndGetAccessToken("folder-owner@example.com");
        outsiderToken = loginAndGetAccessToken("folder-outsider@example.com");
    }

    @AfterEach
    void tearDown() {
        auditRepository.deleteAll();
        folderRepository.deleteAllInBatch();
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void createFolderReturns201WithFields() throws Exception {
        mockMvc.perform(post("/api/folders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Work","position":1}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name").value("Work"))
                .andExpect(jsonPath("$.parentFolderId").isEmpty())
                .andExpect(jsonPath("$.position").value(1))
                .andExpect(jsonPath("$.expanded").value(true));
    }

    @Test
    void createFolderWithoutNameReturns400() throws Exception {
        mockMvc.perform(post("/api/folders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"position":0}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createFolderWithParentReturns201() throws Exception {
        String parentId = createFolder(ownerToken, "Parent", null);

        mockMvc.perform(post("/api/folders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Child\",\"parentFolderId\":\"" + parentId + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentFolderId").value(parentId));
    }

    @Test
    void createFolderWithInvalidParentReturns404() throws Exception {
        mockMvc.perform(post("/api/folders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Orphan","parentFolderId":"nonexistent"}
                                """))
                .andExpect(status().isNotFound());
    }

    @Test
    void createFolderExceedingDepthReturns409() throws Exception {
        String l1 = createFolder(ownerToken, "L1", null);
        String l2 = createFolder(ownerToken, "L2", l1);
        String l3 = createFolder(ownerToken, "L3", l2);
        String l4 = createFolder(ownerToken, "L4", l3);
        String l5 = createFolder(ownerToken, "L5", l4);

        mockMvc.perform(post("/api/folders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"L6\",\"parentFolderId\":\"" + l5 + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void createFolderWithoutAuthReturns401() throws Exception {
        mockMvc.perform(post("/api/folders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Unauth"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void getFolderAsOwnerReturns200() throws Exception {
        String folderId = createFolder(ownerToken, "MyFolder", null);

        mockMvc.perform(get("/api/folders/" + folderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("MyFolder"));
    }

    @Test
    void getFolderNonExistentReturns404() throws Exception {
        mockMvc.perform(get("/api/folders/nonexistent-id")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void getFolderOtherUserReturns404() throws Exception {
        String folderId = createFolder(ownerToken, "Private", null);

        mockMvc.perform(get("/api/folders/" + folderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void listFoldersReturnsAllOwned() throws Exception {
        createFolder(ownerToken, "A", null);
        createFolder(ownerToken, "B", null);

        MvcResult result = mockMvc.perform(get("/api/folders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();

        var json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.size()).isEqualTo(2);
    }

    @Test
    void listFoldersExcludesOtherUsers() throws Exception {
        createFolder(ownerToken, "OwnerFolder", null);
        createFolder(outsiderToken, "OutsiderFolder", null);

        MvcResult result = mockMvc.perform(get("/api/folders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();

        var json = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(json.size()).isEqualTo(1);
        assertThat(json.get(0).get("name").asString()).isEqualTo("OwnerFolder");
    }

    @Test
    void updateFolderNameReturns200() throws Exception {
        String folderId = createFolder(ownerToken, "Old", null);

        mockMvc.perform(patch("/api/folders/" + folderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"New"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New"));
    }

    @Test
    void updateFolderMoveToNewParentReturns200() throws Exception {
        String parentId = createFolder(ownerToken, "Parent", null);
        String childId = createFolder(ownerToken, "Child", null);

        mockMvc.perform(patch("/api/folders/" + childId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentFolderId\":\"" + parentId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parentFolderId").value(parentId));
    }

    @Test
    void updateFolderMoveToRootReturns200() throws Exception {
        String parentId = createFolder(ownerToken, "Parent", null);
        String childId = createFolder(ownerToken, "Child", parentId);

        mockMvc.perform(patch("/api/folders/" + childId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"moveToRoot":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parentFolderId").isEmpty());
    }

    @Test
    void updateFolderCycleReturns409() throws Exception {
        String parentId = createFolder(ownerToken, "Parent", null);
        String childId = createFolder(ownerToken, "Child", parentId);

        mockMvc.perform(patch("/api/folders/" + parentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parentFolderId\":\"" + childId + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void deleteFolderReturns204() throws Exception {
        String folderId = createFolder(ownerToken, "ToDelete", null);

        mockMvc.perform(delete("/api/folders/" + folderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/folders/" + folderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteFolderCascadesSubtree() throws Exception {
        String parentId = createFolder(ownerToken, "Parent", null);
        String childId = createFolder(ownerToken, "Child", parentId);

        mockMvc.perform(delete("/api/folders/" + parentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/folders/" + childId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteFolderNonExistentReturns404() throws Exception {
        mockMvc.perform(delete("/api/folders/nonexistent-id")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void addItemToFolderReturns200() throws Exception {
        String folderId = createFolder(ownerToken, "Work", null);

        mockMvc.perform(post("/api/folders/" + folderId + "/items")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"conversation","id":"conv-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isNotEmpty());
    }

    @Test
    void addItemSingleParentRuleMovesFromOtherFolder() throws Exception {
        String folder1 = createFolder(ownerToken, "Folder1", null);
        String folder2 = createFolder(ownerToken, "Folder2", null);

        mockMvc.perform(post("/api/folders/" + folder1 + "/items")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"conversation","id":"conv-shared"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/folders/" + folder2 + "/items")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"conversation","id":"conv-shared"}
                                """))
                .andExpect(status().isOk());

        MvcResult result = mockMvc.perform(get("/api/folders/" + folder1)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        String items1 = objectMapper.readTree(
                result.getResponse().getContentAsString()).get("items").asString();
        assertThat(items1).doesNotContain("conv-shared");

        MvcResult result2 = mockMvc.perform(get("/api/folders/" + folder2)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        String items2 = objectMapper.readTree(
                result2.getResponse().getContentAsString()).get("items").asString();
        assertThat(items2).contains("conv-shared");
    }

    @Test
    void removeItemFromFolderReturns204() throws Exception {
        String folderId = createFolder(ownerToken, "Work", null);

        mockMvc.perform(post("/api/folders/" + folderId + "/items")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"conversation","id":"conv-1"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/folders/" + folderId + "/items/conversation/conv-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void folderDataAndMetaPersistThroughCycle() throws Exception {
        String folderId = createFolder(ownerToken, "MetaTest", null);

        mockMvc.perform(patch("/api/folders/" + folderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"data":"{\\"color\\":\\"blue\\"}","meta":"{\\"v\\":1}"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/folders/" + folderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("{\"color\":\"blue\"}"))
                .andExpect(jsonPath("$.meta").value("{\"v\":1}"));
    }

    @Test
    void updateFolderPositionAndExpandedPersist() throws Exception {
        String folderId = createFolder(ownerToken, "Positioned", null);

        mockMvc.perform(patch("/api/folders/" + folderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"position":42,"expanded":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.position").value(42))
                .andExpect(jsonPath("$.expanded").value(false));
    }

    private String loginAndGetAccessToken(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(
                result.getResponse().getContentAsString()).get("accessToken").asString();
    }

    private String createFolder(String token, String name, String parentId) throws Exception {
        String body;
        if (parentId != null) {
            body = "{\"name\":\"" + name + "\",\"parentFolderId\":\"" + parentId + "\"}";
        } else {
            body = "{\"name\":\"" + name + "\"}";
        }
        MvcResult result = mockMvc.perform(post("/api/folders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(
                result.getResponse().getContentAsString()).get("id").asString();
    }
}
