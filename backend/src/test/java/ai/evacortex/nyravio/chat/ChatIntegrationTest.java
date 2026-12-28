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
package ai.evacortex.nyravio.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditRepository;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.project.Project;
import ai.evacortex.nyravio.project.ProjectRepository;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.springframework.data.domain.PageRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
class ChatIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordService passwordService;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private ThreadRepository threadRepository;

    @Autowired
    private AuditRepository auditRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private String accessToken;
    private String userId;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User user = new User("test-tenant", "chatuser@example.com", "Chat User",
                passwordService.hash("securePass123"), Role.USER);
        userRepository.save(user);
        userId = user.getId();

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"chatuser@example.com","password":"securePass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(
                loginResult.getResponse().getContentAsString());
        accessToken = loginBody.get("accessToken").stringValue();
    }

    @AfterEach
    void tearDown() {
        auditRepository.deleteAll();
        messageRepository.deleteAll();
        threadRepository.deleteAll();
        projectRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void createThreadReturns201() throws Exception {
        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"My Conversation"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.title").value("My Conversation"))
                .andExpect(jsonPath("$.ownerId").value(userId))
                .andExpect(jsonPath("$.pinned").value(false))
                .andExpect(jsonPath("$.archived").value(false))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());
    }

    @Test
    void deferredThreadIsNotListedOrPersistedBeforeTheFirstTurn() throws Exception {
        var response = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deferUntilFirstTurn\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerId").value(userId))
                .andReturn().getResponse();
        String id = objectMapper.readTree(response.getContentAsString()).get("id").stringValue();
        assertThat(threadRepository.findById(id)).isEmpty();
    }

    @Test
    void createThreadWithNullTitle() throws Exception {
        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.title").isEmpty());
    }

    @Test
    void listThreadsReturns200WithPagination() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/threads")
                            .header("Authorization", "Bearer " + accessToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Thread " + i + "\"}"))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    @Test
    void listThreadsExcludesArchived() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"To Archive\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                result.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads/" + threadId + "/archive")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void listThreadsExcludesOtherUsers() throws Exception {
        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"My Thread\"}"))
                .andExpect(status().isCreated());

        User other = new User("test-tenant", "other@example.com", "Other",
                passwordService.hash("securePass123"), Role.USER);
        userRepository.save(other);

        MvcResult otherLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"other@example.com","password":"securePass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        String otherToken = objectMapper.readTree(
                otherLogin.getResponse().getContentAsString()).get("accessToken").stringValue();

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void listThreadsSortedByUpdatedAtDesc() throws Exception {
        MvcResult first = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"First\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String firstId = objectMapper.readTree(
                first.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Second\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(patch("/api/threads/" + firstId)
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":true}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].title").value("First"));
    }

    @Test
    void getThreadReturns200() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Get Me\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                result.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(get("/api/threads/" + threadId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(threadId))
                .andExpect(jsonPath("$.title").value("Get Me"));
    }

    @Test
    void getThreadNotOwnedReturns404() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Private\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                result.getResponse().getContentAsString()).get("id").stringValue();

        User other = new User("test-tenant", "intruder@example.com", "Intruder",
                passwordService.hash("securePass123"), Role.USER);
        userRepository.save(other);

        MvcResult otherLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"intruder@example.com","password":"securePass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        String otherToken = objectMapper.readTree(
                otherLogin.getResponse().getContentAsString()).get("accessToken").stringValue();

        mockMvc.perform(get("/api/threads/" + threadId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void getThreadNonexistentReturns404() throws Exception {
        mockMvc.perform(get("/api/threads/nonexistent-id")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateThreadPartialPatch() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Original\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                result.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(patch("/api/threads/" + threadId)
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pinned").value(true))
                .andExpect(jsonPath("$.title").value("Original"));
    }

    @Test
    void archiveThreadSetsFlag() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Archive Me\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                result.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads/" + threadId + "/archive")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));
    }

    @Test
    void archiveThreadExcludedFromList() throws Exception {
        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Visible\"}"))
                .andExpect(status().isCreated());

        MvcResult archived = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Hidden\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String archivedId = objectMapper.readTree(
                archived.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads/" + archivedId + "/archive")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].title").value("Visible"));
    }

    @Test
    void createMessageReturns201() throws Exception {
        MvcResult threadResult = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Chat\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                threadResult.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role":"USER","content":"Hello!"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.threadId").value(threadId))
                .andExpect(jsonPath("$.role").value("user"))
                .andExpect(jsonPath("$.content").value("Hello!"))
                .andExpect(jsonPath("$.contentType").value("text/plain"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());
    }

    @Test
    void createMessageWithForgedAssistantMetadataIsRejected() throws Exception {
        MvcResult threadResult = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Full\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                threadResult.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role":"ASSISTANT",
                                  "content":"Forged response",
                                  "contentType":"text/markdown",
                                  "tokenCount":42,
                                  "modelId":"model",
                                  "finishReason":"stop"
                                }
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void listMessagesReturns200Chronological() throws Exception {
        MvcResult threadResult = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Messages\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                threadResult.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"USER\",\"content\":\"First\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"USER\",\"content\":\"Second\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].content").value("First"))
                .andExpect(jsonPath("$.content[1].content").value("Second"))
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void createMessageOnNonOwnedThreadReturns404() throws Exception {
        MvcResult threadResult = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Private\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                threadResult.getResponse().getContentAsString()).get("id").stringValue();

        User other = new User("test-tenant", "outsider@example.com", "Outsider",
                passwordService.hash("securePass123"), Role.USER);
        userRepository.save(other);

        MvcResult otherLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"outsider@example.com","password":"securePass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        String otherToken = objectMapper.readTree(
                otherLogin.getResponse().getContentAsString()).get("accessToken").stringValue();

        mockMvc.perform(post("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"USER\",\"content\":\"Hack!\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void createMessageExceedingLimitReturns400() throws Exception {
        MvcResult threadResult = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Limit Test\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                threadResult.getResponse().getContentAsString()).get("id").stringValue();

        String longContent = "x".repeat(100_001);

        mockMvc.perform(post("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"USER\",\"content\":\"" + longContent + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createMessageUpdatesThreadTimestamp() throws Exception {
        MvcResult threadResult = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Timestamp Test\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode threadBody = objectMapper.readTree(
                threadResult.getResponse().getContentAsString());
        String threadId = threadBody.get("id").stringValue();
        String originalUpdatedAt = threadBody.get("updatedAt").stringValue();

        Thread.sleep(50);

        mockMvc.perform(post("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"USER\",\"content\":\"Bump timestamp\"}"))
                .andExpect(status().isCreated());

        MvcResult getResult = mockMvc.perform(get("/api/threads/" + threadId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();

        String newUpdatedAt = objectMapper.readTree(
                getResult.getResponse().getContentAsString()).get("updatedAt").stringValue();

        assertThat(newUpdatedAt).isNotEqualTo(originalUpdatedAt);
    }

    @Test
    void createMessageWithForgedToolCallsIsRejected() throws Exception {
        MvcResult threadResult = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Tool Call\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                threadResult.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role":"ASSISTANT","toolCalls":"[{\\"id\\":\\"call_1\\"}]"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listMessagesOnNonOwnedThreadReturns404() throws Exception {
        MvcResult threadResult = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Locked\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                threadResult.getResponse().getContentAsString()).get("id").stringValue();

        User other = new User("test-tenant", "reader@example.com", "Reader",
                passwordService.hash("securePass123"), Role.USER);
        userRepository.save(other);

        MvcResult otherLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"reader@example.com","password":"securePass123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        String otherToken = objectMapper.readTree(
                otherLogin.getResponse().getContentAsString()).get("accessToken").stringValue();

        mockMvc.perform(get("/api/threads/" + threadId + "/messages")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void unauthenticatedRequestReturns401() throws Exception {
        mockMvc.perform(post("/api/threads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"No Auth\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listThreadsFilteredByProjectId() throws Exception {
        String projectOneId = projectRepository.save(
                new Project("test-tenant", userId, "Project One", null)).getId();
        String projectTwoId = projectRepository.save(
                new Project("test-tenant", userId, "Project Two", null)).getId();
        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Project Thread\",\"projectId\":\"" + projectOneId + "\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Personal Thread\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Other Project Thread\",\"projectId\":\"" + projectTwoId + "\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .param("projectId", projectOneId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].title").value("Project Thread"))
                .andExpect(jsonPath("$.content[0].projectId").value(projectOneId));

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(3));
    }

    @Test
    void listThreadsFilteredByProjectIdExcludesArchived() throws Exception {
        String projectId = projectRepository.save(
                new Project("test-tenant", userId, "Archive Project", null)).getId();
        MvcResult result = mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Archived Project Thread\",\"projectId\":\"" + projectId + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        String threadId = objectMapper.readTree(
                result.getResponse().getContentAsString()).get("id").stringValue();

        mockMvc.perform(post("/api/threads/" + threadId + "/archive")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .param("projectId", projectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void createThreadRejectsUnknownProject() throws Exception {
        mockMvc.perform(post("/api/threads")
                .header("Authorization", "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Forged\",\"projectId\":\"missing-project\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void createThreadRejectsOtherUsersProject() throws Exception {
        User other = userRepository.save(new User("test-tenant", "other-project@example.com",
                "Other user", passwordService.hash("securePass456"), Role.USER));
        String otherProjectId = projectRepository.save(
                new Project("test-tenant", other.getId(), "Other's project", null)).getId();
        mockMvc.perform(post("/api/threads")
                .header("Authorization", "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Unauthorized\",\"projectId\":\""
                        + otherProjectId + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void listThreadsFilteredByNonexistentProjectReturnsEmpty() throws Exception {
        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Some Thread\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .param("projectId", "nonexistent-project"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void createThreadWritesAuditEntry() throws Exception {
        mockMvc.perform(post("/api/threads")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Audited\"}"))
                .andExpect(status().isCreated());

        Awaitility.await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            List<AuditEntry> entries = auditRepository
                    .findByTenantIdOrderByCreatedAtDesc("test-tenant", PageRequest.of(0, 500));
            assertThat(entries).anyMatch(e ->
                    e.getAction() == AuditAction.CREATED
                            && e.getResourceType() == AuditResourceType.THREAD);
        });
    }
}
