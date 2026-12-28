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
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.evacortex.nyravio.identity.PasswordService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.model.ModelProperties;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

class ModelCatalogPostgresTest extends PostgresIntegrationTestBase {
    @Autowired WebApplicationContext context;
    @Autowired ModelRepository models;
    @Autowired ModelProperties limits;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired TenantRepository tenants;
    @Autowired PasswordService passwords;
    @Autowired ObjectMapper mapper;

    private MockMvc mvc;
    private final String tenant = "test-tenant";

    private String login(User user) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "email", user.getEmail(), "password", "securePass123"))))
                .andExpect(status().isOk()).andReturn();
        return "Bearer " + mapper.readTree(result.getResponse().getContentAsString())
                .get("accessToken").stringValue();
    }

    @Test
    void onlyAdministratorsCanPageAndRestoreTheirTenantsDeletedModels() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").header("X-Requested-With", "Nyravio")).build();
        String other = UUID.randomUUID().toString();
        String hash = passwords.hash("securePass123");
        tenants.save(new Tenant(other, "Other"));
        var outsider = users.save(new User(other, other + "@example.test", "Other", hash, Role.ADMIN));
        var foreign = new RegisteredModel(other, outsider.getId(), "Foreign", "foreign");
        foreign.setDeleted(true);
        models.save(foreign);
        var admin = users.save(new User(tenant, UUID.randomUUID() + "@example.test", "Admin", hash, Role.ADMIN));
        var member = users.save(new User(tenant, UUID.randomUUID() + "@example.test", "Member", hash, Role.USER));
        String auth = login(admin);
        String user = login(member);
        var first = models.save(new RegisteredModel(tenant, admin.getId(), "First", "one"));
        var second = models.save(new RegisteredModel(tenant, admin.getId(), "Second", "two"));
        String path = "/api/models";
        String restore = path + "/" + first.getId() + "/restore";
        try {
            mvc.perform(get(path).param("requireRoute", "true").header("Authorization", auth))
                    .andExpect(header().string("X-Model-Setup", "connect"))
                    .andExpect(jsonPath("$.length()").value(0));
            mvc.perform(get(path).param("requireRoute", "true").header("Authorization", user))
                    .andExpect(header().string("X-Model-Setup", "unroutable"))
                    .andExpect(jsonPath("$.length()").value(0));
            first.setProviderConnectionId("7654321");
            models.save(first);
            mvc.perform(get(path).header("Authorization", user))
                    .andExpect(jsonPath("$.length()").value(2));
            mvc.perform(get(path).param("excludeUnavailableBindings", "true").header("Authorization", user))
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].id").value(second.getId()));
            mvc.perform(get(path).param("excludeUnavailableBindings", "true").param("size", "1")
                            .header("Authorization", user))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0))
                    .andExpect(header().string("X-Next-Cursor", first.getId()));
            for (var model : List.of(first, second)) {
                mvc.perform(post(path + "/" + model.getId() + "/delete").header("Authorization", auth))
                        .andExpect(status().is2xxSuccessful());
            }
            for (String token : List.of(auth, user)) {
                mvc.perform(get(path).header("Authorization", token)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.length()").value(0));
            }
            mvc.perform(get(path).param("includeDeleted", "true").header("Authorization", auth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
            mvc.perform(get(path).param("includeDeleted", "true").header("Authorization", user))
                    .andExpect(status().isForbidden());
            mvc.perform(post(restore).header("Authorization", user)).andExpect(status().isForbidden());
            mvc.perform(post(path + "/" + foreign.getId() + "/restore").header("Authorization", auth))
                    .andExpect(status().isNotFound());
            var page = mvc.perform(get(path).param("includeDeleted", "true").param("size", "1")
                            .header("Authorization", auth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].deleted").value(true))
                    .andExpect(jsonPath("$[0].id").value(first.getId())).andReturn().getResponse();
            assertThat(page.getHeader("X-Has-More")).isEqualTo("true");
            assertThat(page.getHeader("X-Next-Cursor")).isEqualTo(first.getId());
            mvc.perform(get(path).param("includeDeleted", "true").param("after", first.getId())
                            .header("Authorization", auth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].id").value(second.getId()));
            mvc.perform(get(path).param("includeDeleted", "true").param("after", foreign.getId())
                            .header("Authorization", auth)).andExpect(status().isNotFound());
            mvc.perform(post(restore).header("Authorization", auth)).andExpect(status().isConflict());
            var unavailable = models.findById(first.getId()).orElseThrow();
            assertThat(unavailable.isDeleted()).isTrue();
            assertThat(unavailable.getProviderConnectionId()).isEqualTo("7654321");
            unavailable.setProviderConnectionId(null);
            models.save(unavailable);
            mvc.perform(post(restore).header("Authorization", auth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(false));
            mvc.perform(post(restore).header("Authorization", auth)).andExpect(status().isNotFound());
            mvc.perform(post(path + "/" + first.getId() + "/delete").header("Authorization", auth))
                    .andExpect(status().is2xxSuccessful());
            models.save(new RegisteredModel(tenant, admin.getId(), "First", "duplicate"));
            mvc.perform(post(restore).header("Authorization", auth)).andExpect(status().isConflict());
            // Use the shared PostgreSQL context and fill the remaining slots in one statement.
            jdbc.update("""
                    INSERT INTO registered_models
                        (id, tenant_id, owner_id, display_name, base_model_id, created_at, updated_at)
                    SELECT gen_random_uuid()::text, ?, ?, 'Quota ' || n, 'base', now(), now()
                    FROM generate_series(1, ?) AS n
                    """, tenant, admin.getId(), limits.maxModelsPerTenant() - 1);
            assertThat(models.countByTenantIdAndDeletedFalse(tenant)).isEqualTo(limits.maxModelsPerTenant());
            mvc.perform(post(path + "/" + second.getId() + "/restore").header("Authorization", auth))
                    .andExpect(status().isConflict());
        } finally {
            jdbc.update("DELETE FROM registered_models WHERE owner_id IN (?, ?)", admin.getId(), outsider.getId());
        }
    }
}
