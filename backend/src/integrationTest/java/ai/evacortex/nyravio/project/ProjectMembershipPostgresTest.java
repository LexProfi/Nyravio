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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

class ProjectMembershipPostgresTest extends PostgresIntegrationTestBase {
    @Autowired DataSource dataSource;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired ProjectRepository projects;
    @Autowired ProjectMemberRepository members;
    @Autowired ProjectService service;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean AuditService audit;

    private final String tenant = UUID.randomUUID().toString();
    private String owner;
    private String target;
    private String project;

    @BeforeEach
    void setup() {
        tenants.save(new Tenant(tenant, "Membership"));
        TenantContext.set(tenant);
        owner = users.save(new User(tenant, "owner@example.test", "Owner", "hash", Role.USER)).getId();
        target = users.save(new User(tenant, "target@example.test", "Target", "hash", Role.USER)).getId();
        project = projects.save(new Project(tenant, owner, "Project", null)).getId();
    }

    @AfterEach
    void cleanup() {
        try {
            jdbc.update("delete from projects where tenant_id = ?", tenant);
            jdbc.update("delete from users where tenant_id = ?", tenant);
            jdbc.update("delete from audit_log where tenant_id = ?", tenant);
            jdbc.update("delete from tenants where id = ?", tenant);
        } finally {
            TenantContext.clear();
        }
    }

    private String assign() {
        TenantContext.set(tenant);
        try {
            return service.addMember(project, tenant, owner, target).getId();
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void concurrentAssignmentsReturnOneCanonicalIdAndEmitOneAudit() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2);
             var gate = dataSource.getConnection();
             var statement = gate.createStatement()) {
            gate.setAutoCommit(false);
            try {
                // Both transactions can read but neither can complete its insert yet.
                statement.execute("lock table project_members in share mode");
                var left = pool.submit(this::assign);
                var right = pool.submit(this::assign);
                await().atMost(20, TimeUnit.SECONDS).untilAsserted(() -> {
                    try (var rows = statement.executeQuery("""
                            select count(distinct pid) from pg_locks
                            where relation = 'project_members'::regclass and mode = 'RowExclusiveLock'
                              and not granted and pg_backend_pid() = any(pg_blocking_pids(pid))
                            """)) {
                        rows.next();
                        assertThat(rows.getInt(1)).isEqualTo(2);
                    }
                });
                gate.commit();
                String id = left.get(10, TimeUnit.SECONDS);
                assertThat(right.get(10, TimeUnit.SECONDS)).isEqualTo(id);
                assertThat(members.countByProjectId(project)).isOne();
                assertThat(members.findByProjectIdAndUserId(project, target).orElseThrow().getId()).isEqualTo(id);
                verify(audit).record(argThat(e -> project.equals(e.getResourceId())
                        && e.getAction() == AuditAction.ASSIGNED));
                await().untilAsserted(() -> assertThat(jdbc.queryForObject("""
                        select count(*) from audit_log where tenant_id = ? and resource_id = ?
                        and action = 'ASSIGNED' and actor_id = ?
                        """, Integer.class, tenant, project, owner)).isOne());
            } finally {
                gate.rollback();
            }
        }
    }

    @Test
    void unrelatedPrimaryKeyConflictIsNotIgnored() {
        var candidate = new ProjectMember(project, target);
        var other = projects.save(new Project(tenant, owner, "Other", null));
        jdbc.update("insert into project_members (id, project_id, user_id, joined_at) values (?, ?, ?, now())",
                candidate.getId(), other.getId(), target);
        assertThatThrownBy(() ->
                transactions.executeWithoutResult(status -> members.insertIfAbsent(candidate)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(members.countByProjectId(project)).isZero();
    }

    @Test
    void outerRollbackDiscardsMembershipAndAssignmentAudit() {
        transactions.executeWithoutResult(status -> {
            service.addMember(project, tenant, owner, target);
            assertThat(members.countByProjectId(project)).isOne();
            status.setRollbackOnly();
        });
        assertThat(members.countByProjectId(project)).isZero();
        verify(audit, never()).record(argThat(e -> project.equals(e.getResourceId())));
    }
}
