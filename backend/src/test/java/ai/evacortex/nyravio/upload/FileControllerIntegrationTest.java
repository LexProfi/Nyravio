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
package ai.evacortex.nyravio.upload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class FileControllerIntegrationTest {

    @TempDir
    static Path tempStorage;

    @DynamicPropertySource
    static void overrideStorage(DynamicPropertyRegistry registry) {
        registry.add("nyravio.storage.base-directory", () -> tempStorage.toString());
    }

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private FileUploadRepository fileUploadRepository;
    @Autowired private ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private String accessToken;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        User user = new User("test-tenant", "fileuser@example.com", "File User",
                passwordService.hash("securePass123"), Role.USER);
        userRepository.save(user);

        MvcResult loginResult = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/api/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"email":"fileuser@example.com","password":"securePass123"}
                                        """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginBody = objectMapper.readTree(
                loginResult.getResponse().getContentAsString());
        accessToken = loginBody.get("accessToken").stringValue();
    }

    @AfterEach
    void tearDown() {
        fileUploadRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void uploadReturns201WithMetadata() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "document.txt", "text/plain", "hello world".getBytes());

        MvcResult result = mockMvc.perform(multipart("/api/files")
                        .file(file)
                        .header("Authorization", "Bearer " + accessToken))
                .andReturn();

        int httpStatus = result.getResponse().getStatus();
        String responseBody = result.getResponse().getContentAsString();
        String exChain = describeException(result.getResolvedException());
        assertThat(httpStatus)
                .as("Upload response (body=%s, exChain=%s)", responseBody, exChain)
                .isEqualTo(201);

        JsonNode body = objectMapper.readTree(responseBody);
        assertThat(body.get("id").stringValue()).isNotEmpty();
        assertThat(body.get("originalFilename").stringValue()).isEqualTo("document.txt");
        assertThat(body.get("fileSize").longValue()).isEqualTo(11);
        assertThat(body.get("contentType").stringValue()).isEqualTo("text/plain");
        assertThat(body.get("status").stringValue()).isEqualTo("READY");
        assertThat(body.get("createdAt").stringValue()).isNotEmpty();
    }

    @Test
    void uploadPngDetectsContentType() throws Exception {
        byte[] pngData = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "application/octet-stream", pngData);

        MvcResult result = mockMvc.perform(multipart("/api/files")
                        .file(file)
                        .header("Authorization", "Bearer " + accessToken))
                .andReturn();

        String exChain = describeException(result.getResolvedException());
        assertThat(result.getResponse().getStatus())
                .as("PNG upload (body=%s, exChain=%s)",
                        result.getResponse().getContentAsString(), exChain)
                .isEqualTo(201);
        assertThat(objectMapper.readTree(result.getResponse().getContentAsString())
                .get("contentType").stringValue()).isEqualTo("image/png");
    }

    @Test
    void uploadWithoutAuthReturns401() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "secret.txt", "text/plain", "data".getBytes());

        mockMvc.perform(multipart("/api/files").file(file))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listFilesReturns200WithPagination() throws Exception {
        uploadFile("file1.txt", "one");
        uploadFile("file2.txt", "two");
        uploadFile("file3.txt", "three");

        mockMvc.perform(get("/api/files")
                        .header("Authorization", "Bearer " + accessToken)
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    @Test
    void listFilesEmptyReturns200() throws Exception {
        mockMvc.perform(get("/api/files")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void getMetadataReturns200() throws Exception {
        String fileId = uploadFile("meta.txt", "metadata content");

        mockMvc.perform(get("/api/files/" + fileId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(fileId))
                .andExpect(jsonPath("$.originalFilename").value("meta.txt"))
                .andExpect(jsonPath("$.contentType").value("text/plain"));
    }

    @Test
    void getMetadataNotFoundReturns404() throws Exception {
        mockMvc.perform(get("/api/files/nonexistent-id")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void getContentReturnsFileBytes() throws Exception {
        String content = "file body content";
        String fileId = uploadFile("body.txt", content);

        MvcResult result = mockMvc.perform(get("/api/files/" + fileId + "/content")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/plain"))
                .andExpect(header().exists("Content-Disposition"))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).isEqualTo(content);
    }

    @Test
    void getContentNotFoundReturns404() throws Exception {
        mockMvc.perform(get("/api/files/nonexistent-id/content")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteReturns204() throws Exception {
        String fileId = uploadFile("deleteme.txt", "ephemeral");

        mockMvc.perform(delete("/api/files/" + fileId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void deletedFileBecomesInvisible() throws Exception {
        String fileId = uploadFile("vanish.txt", "gone");

        mockMvc.perform(delete("/api/files/" + fileId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/files/" + fileId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/files/" + fileId + "/content")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void ownerIsolationPreventsAccess() throws Exception {
        String fileId = uploadFile("private.txt", "secret data");

        User other = new User("test-tenant", "otherfile@example.com", "Other File",
                passwordService.hash("securePass123"), Role.USER);
        userRepository.save(other);

        MvcResult otherLogin = mockMvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/api/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"email":"otherfile@example.com","password":"securePass123"}
                                        """))
                .andExpect(status().isOk())
                .andReturn();

        String otherToken = objectMapper.readTree(
                otherLogin.getResponse().getContentAsString()).get("accessToken").stringValue();

        mockMvc.perform(get("/api/files/" + fileId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/files/" + fileId + "/content")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void uploadThenListShowsFile() throws Exception {
        String fileId = uploadFile("listed.txt", "visible");

        mockMvc.perform(get("/api/files")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(fileId))
                .andExpect(jsonPath("$.content[0].originalFilename").value("listed.txt"));
    }

    private String uploadFile(String filename, String content) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", filename, "text/plain", content.getBytes());

        MvcResult result = mockMvc.perform(multipart("/api/files")
                        .file(file)
                        .header("Authorization", "Bearer " + accessToken))
                .andReturn();

        int httpStatus = result.getResponse().getStatus();
        String responseBody = result.getResponse().getContentAsString();
        String exChain = describeException(result.getResolvedException());
        assertThat(httpStatus)
                .as("Upload '%s' (body=%s, exChain=%s)",
                        filename, responseBody, exChain)
                .isEqualTo(201);

        JsonNode body = objectMapper.readTree(responseBody);
        return body.get("id").stringValue();
    }

    private static String describeException(Exception ex) {
        if (ex == null) return "none";
        StringBuilder sb = new StringBuilder();
        Throwable t = ex;
        while (t != null) {
            if (sb.length() > 0) sb.append(" -> ");
            sb.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage());
            t = t.getCause();
        }
        return sb.toString();
    }
}
