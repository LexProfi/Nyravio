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
package ai.evacortex.nyravio.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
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
class UserAdminIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private TokenRevocationRepository revocationRepository;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TenantRepository tenantRepository;

    private MockMvc mockMvc;
    private String adminToken;
    private User admin;
    private User regularUser;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/").header("X-Requested-With", "Nyravio"))
                .build();

        admin = new User("test-tenant", "useradmin@example.com", "Admin User",
                passwordService.hash("adminPassword123"), Role.ADMIN);
        userRepository.save(admin);

        regularUser = new User("test-tenant", "regular@example.com", "Regular User",
                passwordService.hash("regularPass123"), Role.USER);
        userRepository.save(regularUser);

        adminToken = loginAndGetToken("useradmin@example.com", "adminPassword123");
    }

    @AfterEach
    void tearDown() {
        sessionRepository.deleteAll();
        revocationRepository.deleteAll();
        userRepository.deleteAll();
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.get("accessToken").stringValue();
    }

    @Test
    void localAccountsRequireAdminAndCannotEscalate() throws Exception {
        String userToken = loginAndGetToken("regular@example.com", "regularPass123");
        String body = """
                {"email":"NewColleague@Example.com","displayName":"New colleague","password":"newColleague571A"}
                """;
        mockMvc.perform(post("/api/admin/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(body.replace("}", ",\"role\":\"SYSTEM_ADMIN\"}")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist());
        mockMvc.perform(post("/api/admin/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(body.replace("NewColleague@Example", "newcolleague@example"))).andExpect(status().isConflict());
        loginAndGetToken("newcolleague@example.com", "newColleague571A");
        mockMvc.perform(get("/api/admin/users?query=COLLEAGUE").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Nested
    class ListUsers {

        @Test
        void returnsPagedUsersForTenant() throws Exception {
            mockMvc.perform(get("/api/admin/users")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isArray())
                    .andExpect(jsonPath("$.content.length()").value(2))
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.content[0].id").isString())
                    .andExpect(jsonPath("$.content[0].email").isString())
                    .andExpect(jsonPath("$.content[0].displayName").isString())
                    .andExpect(jsonPath("$.content[0].role").isString())
                    .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist())
                    .andExpect(jsonPath("$.content[0].apiKeyHash").doesNotExist())
                    .andExpect(jsonPath("$.content[0].totpSecret").doesNotExist());
        }

        @Test
        void supportsPagination() throws Exception {
            mockMvc.perform(get("/api/admin/users")
                            .param("page", "0")
                            .param("size", "1")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(1))
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.totalPages").value(2));
        }

        @Test
        void clampsMaxSize() throws Exception {
            mockMvc.perform(get("/api/admin/users")
                            .param("size", "999")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.size").value(200));
        }

        @Test
        void requiresAdminRole() throws Exception {
            String userToken = loginAndGetToken("regular@example.com", "regularPass123");

            mockMvc.perform(get("/api/admin/users")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isForbidden());
        }

        @Test
        void isolatesByTenant() throws Exception {
            Tenant otherTenant = new Tenant("other-tenant", "Other Org");
            tenantRepository.save(otherTenant);
            try {
                User otherTenantUser = new User("other-tenant", "other@example.com", "Other",
                        passwordService.hash("otherPass123"), Role.USER);
                userRepository.save(otherTenantUser);

                mockMvc.perform(get("/api/admin/users")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.totalElements").value(2));
            } finally {
                userRepository.findByTenantIdAndEmail("other-tenant", "other@example.com")
                        .ifPresent(userRepository::delete);
                tenantRepository.deleteById("other-tenant");
            }
        }
    }

    @Nested
    class GetUser {

        @Test
        void returnsSingleUser() throws Exception {
            mockMvc.perform(get("/api/admin/users/" + regularUser.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(regularUser.getId()))
                    .andExpect(jsonPath("$.email").value("regular@example.com"))
                    .andExpect(jsonPath("$.displayName").value("Regular User"))
                    .andExpect(jsonPath("$.role").value("USER"))
                    .andExpect(jsonPath("$.enabled").value(true))
                    .andExpect(jsonPath("$.locked").value(false));
        }

        @Test
        void returnsNotFoundForMissingUser() throws Exception {
            mockMvc.perform(get("/api/admin/users/nonexistent-id")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isNotFound());
        }

        @Test
        void returnsNotFoundForOtherTenantUser() throws Exception {
            Tenant otherTenant = new Tenant("other-tenant", "Other Org");
            tenantRepository.save(otherTenant);
            try {
                User otherTenantUser = new User("other-tenant", "other@example.com", "Other",
                        passwordService.hash("otherPass123"), Role.USER);
                userRepository.save(otherTenantUser);

                mockMvc.perform(get("/api/admin/users/" + otherTenantUser.getId())
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                        .andExpect(status().isNotFound());
            } finally {
                userRepository.findByTenantIdAndEmail("other-tenant", "other@example.com")
                        .ifPresent(userRepository::delete);
                tenantRepository.deleteById("other-tenant");
            }
        }
    }

    @Nested
    class UpdateUser {

        @Test
        void updatesDisplayName() throws Exception {
            mockMvc.perform(patch("/api/admin/users/" + regularUser.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"displayName\":\"New Name\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.displayName").value("New Name"))
                    .andExpect(jsonPath("$.role").value("USER"));

            User updated = userRepository.findById(regularUser.getId()).orElseThrow();
            assertThat(updated.getDisplayName()).isEqualTo("New Name");
        }

        @Test
        void updatesRole() throws Exception {
            mockMvc.perform(patch("/api/admin/users/" + regularUser.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"ADMIN\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.role").value("ADMIN"));

            User updated = userRepository.findById(regularUser.getId()).orElseThrow();
            assertThat(updated.getRole()).isEqualTo(Role.ADMIN);
        }

        @Test
        void roleChangeRevokesTokens() throws Exception {
            String userToken = loginAndGetToken("regular@example.com", "regularPass123");

            mockMvc.perform(patch("/api/admin/users/" + regularUser.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"ADMIN\"}"))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/admin/users")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void cannotDemoteLastAdmin() throws Exception {
            mockMvc.perform(patch("/api/admin/users/" + admin.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"USER\"}"))
                    .andExpect(status().isForbidden());
        }

        @Test
        void canDemoteAdminWhenOtherAdminExists() throws Exception {
            User secondAdmin = new User("test-tenant", "admin2@example.com", "Admin 2",
                    passwordService.hash("admin2Pass123"), Role.ADMIN);
            userRepository.save(secondAdmin);

            mockMvc.perform(patch("/api/admin/users/" + secondAdmin.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"USER\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.role").value("USER"));
        }

        @Test
        void returnsNotFoundForMissingUser() throws Exception {
            mockMvc.perform(patch("/api/admin/users/nonexistent-id")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"displayName\":\"X\"}"))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    class DisableUser {

        @Test
        void disablesUser() throws Exception {
            mockMvc.perform(post("/api/admin/users/" + regularUser.getId() + "/disable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isNoContent());

            User updated = userRepository.findById(regularUser.getId()).orElseThrow();
            assertThat(updated.isEnabled()).isFalse();
        }

        @Test
        void disabledUserTokenIsRevoked() throws Exception {
            String userToken = loginAndGetToken("regular@example.com", "regularPass123");

            mockMvc.perform(post("/api/admin/users/" + regularUser.getId() + "/disable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isNoContent());

            mockMvc.perform(get("/api/admin/users/" + regularUser.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void cannotDisableSelf() throws Exception {
            mockMvc.perform(post("/api/admin/users/" + admin.getId() + "/disable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isForbidden());
        }

        @Test
        void cannotDisableLastAdmin() throws Exception {
            User adminUser2 = new User("test-tenant", "target-admin@example.com", "Target Admin",
                    passwordService.hash("targetAdminPass123"), Role.ADMIN);
            userRepository.save(adminUser2);

            mockMvc.perform(post("/api/admin/users/" + admin.getId() + "/disable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isForbidden());

            String admin2Token = loginAndGetToken("target-admin@example.com", "targetAdminPass123");
            mockMvc.perform(post("/api/admin/users/" + admin.getId() + "/disable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin2Token))
                    .andExpect(status().isNoContent());

            mockMvc.perform(post("/api/admin/users/" + adminUser2.getId() + "/disable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin2Token))
                    .andExpect(status().isForbidden());
        }

        @Test
        void conflictIfAlreadyDisabled() throws Exception {
            regularUser.setEnabled(false);
            userRepository.save(regularUser);

            mockMvc.perform(post("/api/admin/users/" + regularUser.getId() + "/disable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isConflict());
        }
    }

    @Nested
    class EnableUser {

        @Test
        void enablesDisabledUser() throws Exception {
            regularUser.setEnabled(false);
            userRepository.save(regularUser);

            mockMvc.perform(post("/api/admin/users/" + regularUser.getId() + "/enable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isNoContent());

            User updated = userRepository.findById(regularUser.getId()).orElseThrow();
            assertThat(updated.isEnabled()).isTrue();
        }

        @Test
        void conflictIfAlreadyEnabled() throws Exception {
            mockMvc.perform(post("/api/admin/users/" + regularUser.getId() + "/enable")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isConflict());
        }
    }

    @Nested
    class UnlockUser {

        @Test
        void unlocksLockedUser() throws Exception {
            regularUser.setLockedUntil(Instant.now().plusSeconds(900));
            regularUser.setLockoutLevel(2);
            regularUser.setFailedLoginAttempts(3);
            userRepository.save(regularUser);

            mockMvc.perform(post("/api/admin/users/" + regularUser.getId() + "/unlock")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isNoContent());

            User updated = userRepository.findById(regularUser.getId()).orElseThrow();
            assertThat(updated.getLockedUntil()).isNull();
            assertThat(updated.getLockoutLevel()).isZero();
            assertThat(updated.getFailedLoginAttempts()).isZero();
        }

        @Test
        void unlockedUserCanLogin() throws Exception {
            regularUser.setLockedUntil(Instant.now().plusSeconds(900));
            regularUser.setLockoutLevel(1);
            userRepository.save(regularUser);

            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"regular@example.com\",\"password\":\"regularPass123\"}"))
                    .andExpect(status().isUnauthorized());

            mockMvc.perform(post("/api/admin/users/" + regularUser.getId() + "/unlock")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isNoContent());

            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"regular@example.com\",\"password\":\"regularPass123\"}"))
                    .andExpect(status().isOk());
        }

        @Test
        void requiresAdminRole() throws Exception {
            String userToken = loginAndGetToken("regular@example.com", "regularPass123");

            mockMvc.perform(post("/api/admin/users/" + regularUser.getId() + "/unlock")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                    .andExpect(status().isForbidden());
        }

        @Test
        void returnsNotFoundForMissingUser() throws Exception {
            mockMvc.perform(post("/api/admin/users/nonexistent-id/unlock")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isNotFound());
        }
    }
}
