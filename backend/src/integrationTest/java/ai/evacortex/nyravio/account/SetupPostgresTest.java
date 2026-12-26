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
package ai.evacortex.nyravio.account;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.identity.AuthCookieService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.startup.SetupProperties;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantBinding;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.support.TransactionTemplate;

class SetupPostgresTest extends PostgresIntegrationTestBase {
    private final String tenant = "setup-" + UUID.randomUUID();
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private SetupController setup;
    @Autowired TenantRepository tenants;
    @Autowired TenantBinding installation;
    @Autowired UserRepository users;
    @Autowired AdminConfigRepository config;
    @Autowired SessionRepository sessions;
    @Autowired TransactionTemplate transactions;

    @BeforeEach
    void configureSetup(@Autowired ApplicationContext parent) {
        // A second Boot context would clean the PostgreSQL schema shared by other test beans.
        context.setParent(parent);
        context.registerBean(TenantBinding.class, () -> new TenantBinding(true, tenant),
                definition -> definition.setPrimary(true));
        context.registerBean(SetupProperties.class, () -> new SetupProperties(null, "local-setup-proof"),
                definition -> definition.setPrimary(true));
        context.register(SetupService.class, SetupController.class);
        context.refresh();
        setup = context.getBean(SetupController.class);
    }

    @AfterEach
    void closeSetup() {
        context.close();
    }

    @Test
    void loopbackCannotBypassConfiguredSetupToken() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        var response = new MockHttpServletResponse();
        var body = new SetupRequest("admin@example.test", "Admin", "admin-password1");
        assertThat(setup.setup(body, request, response).getStatusCode().value()).isEqualTo(403);
        request.addHeader("X-Setup-Token", "invalid");
        assertThat(setup.setup(body, request, response).getStatusCode().value()).isEqualTo(403);
        assertThat(response.getCookies()).isEmpty();
    }

    @Test
    void concurrentSetupCreatesOneAdministratorAndPublishesOnlyTheCommittedSession() throws Exception {
        tenants.save(new Tenant(tenant, "Setup"));
        long originalUsers = users.countByTenantId(installation.defaultId());
        var barrier = new CyclicBarrier(2);
        var first = new MockHttpServletResponse();
        var second = new MockHttpServletResponse();
        var emails = List.of("first@example.test", "second@example.test");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> register(emails.getFirst(), barrier, first));
            var b = pool.submit(() -> register(emails.getLast(), barrier, second));
            int firstStatus = a.get(20, TimeUnit.SECONDS);
            int secondStatus = b.get(20, TimeUnit.SECONDS);
            assertThat(List.of(firstStatus, secondStatus)).containsExactlyInAnyOrder(201, 409);
            assertThat((firstStatus == 201 ? first : second).getCookie(AuthCookieService.REFRESH_TOKEN_COOKIE))
                    .isNotNull();
            assertThat((firstStatus == 409 ? first : second).getCookies()).isEmpty();
            assertThat(users.countByTenantId(tenant)).isOne();
            assertThat(users.countByTenantId(installation.defaultId())).isEqualTo(originalUsers);
            var admin = users.findByTenantIdAndEmail(tenant, emails.get(firstStatus == 201 ? 0 : 1)).orElseThrow();
            assertThat(admin.getRole()).isEqualTo(Role.SYSTEM_ADMIN);
            assertThat(config.findByTenantIdAndConfigKey(tenant, "setup.completed")).isPresent();
            assertThat(sessions.countByUserIdAndTenantIdAndExpiresAtAfter(admin.getId(), tenant, Instant.now())).isOne();
        } finally {
            transactions.executeWithoutResult(status -> {
                for (String email : emails) {
                    users.findByTenantIdAndEmail(tenant, email).ifPresent(user -> {
                        sessions.deleteAllByUserId(user.getId());
                        users.delete(user);
                    });
                }
                config.deleteByTenantIdAndConfigKey(tenant, "setup.completed");
                tenants.deleteById(tenant);
            });
        }
    }

    private int register(String email, CyclicBarrier barrier, MockHttpServletResponse response) throws Exception {
        TenantContext.set(tenant);
        try {
            var request = new MockHttpServletRequest();
            request.setRemoteAddr("192.0.2.1");
            request.addHeader("X-Setup-Token", "local-setup-proof");
            barrier.await(10, TimeUnit.SECONDS);
            return setup.setup(new SetupRequest(email, "Admin", "admin-password1"), request, response)
                    .getStatusCode().value();
        } finally {
            TenantContext.clear();
        }
    }
}
